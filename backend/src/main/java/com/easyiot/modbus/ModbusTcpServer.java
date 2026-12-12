package com.easyiot.modbus;

import com.easyiot.common.BizException;
import com.easyiot.entity.IotGateway;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.*;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.ByteToMessageDecoder;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** TCP listener, Modbus master. Never dial back a peer address or run JDBC on the event loop. */
@Component
public class ModbusTcpServer {
    private final String host;
    private final int port;
    private final ConcurrentSkipListMap<String, Binding> bindings = new ConcurrentSkipListMap<>();
    private final AtomicInteger connections = new AtomicInteger();
    private NioEventLoopGroup group;
    private Channel listener;

    public ModbusTcpServer(@Value("${iot.modbus-server.host}") String host,
                           @Value("${iot.modbus-server.port}") int port) {
        this.host = host;
        this.port = port;
    }

    public synchronized Binding register(IotGateway gateway, int timeoutMs, Runnable disconnected) {
        Binding binding = new Binding(gateway, timeoutMs, disconnected);
        String lower = bindings.floorKey(binding.code);
        String higher = bindings.ceilingKey(binding.code);
        if ((lower != null && binding.code.startsWith(lower)) || (higher != null && higher.startsWith(binding.code))) {
            throw new BizException("网关心跳冲突");
        }
        if (listener == null) {
            group = new NioEventLoopGroup(2);
            try {
                listener = new ServerBootstrap().group(group).channel(NioServerSocketChannel.class)
                        .childOption(ChannelOption.TCP_NODELAY, true)
                        .childHandler(new ChannelInitializer<SocketChannel>() {
                            @Override protected void initChannel(SocketChannel channel) {
                                if (connections.incrementAndGet() > 2048) {
                                    connections.decrementAndGet();
                                    channel.close();
                                    return;
                                }
                                channel.closeFuture().addListener(f -> connections.decrementAndGet());
                                channel.pipeline().addLast(new Peer());
                            }
                        }).bind(host, port).syncUninterruptibly().channel();
            } catch (Exception e) {
                closeListener();
                throw new BizException("Modbus TCP 监听失败，请检查 " + host + ":" + port);
            }
        }
        bindings.put(binding.code, binding);
        return binding;
    }

    public synchronized int port() {
        return listener == null ? port : ((InetSocketAddress) listener.localAddress()).getPort();
    }

    public ModbusTcpClient requireClient(IotGateway gateway) {
        Binding binding = bindings.get(gateway.getReverseCode());
        ModbusTcpClient client = binding == null ? null : binding.client();
        if (client == null || !gateway.getId().equals(binding.id)) {
            throw new BizException("Modbus TCP 网关未连接，请检查运行状态和设备心跳");
        }
        return client;
    }

    public void describe(IotGateway gateway, Map<String, Object> info) {
        Binding binding = bindings.get(gateway.getReverseCode());
        Peer peer = binding != null && gateway.getId().equals(binding.id) ? binding.current.get() : null;
        info.put("listenPort", port());
        info.put("connected", peer != null && peer.channel.isActive());
        if (peer != null && peer.channel.isActive()) {
            InetSocketAddress address = peer.address;
            info.put("remoteIp", address.getAddress().getHostAddress());
            info.put("remotePort", address.getPort());
            info.put("connectedAt", peer.connectedAt);
            info.put("lastHeartbeatAt", peer.lastHeartbeatAt);
        }
    }

    @PreDestroy
    public synchronized void shutdown() {
        for (Binding binding : List.copyOf(bindings.values())) binding.close();
        closeListener();
    }

    private void closeListener() {
        if (listener != null) listener.close().awaitUninterruptibly();
        listener = null;
        if (group != null) group.shutdownGracefully(0, 2, TimeUnit.SECONDS);
        group = null;
    }

    /** Stable while the gateway is running, even across device reconnects. */
    public final class Binding implements AutoCloseable {
        private final Long id;
        private final String code;
        private final byte[] heartbeat;
        private final int timeoutMs;
        private final int heartbeatTimeout;
        private final Runnable disconnected;
        private final AtomicReference<Peer> current = new AtomicReference<>();

        private Binding(IotGateway gateway, int timeoutMs, Runnable disconnected) {
            id = gateway.getId();
            code = gateway.getReverseCode();
            heartbeat = HexFormat.of().parseHex(code);
            this.timeoutMs = timeoutMs;
            heartbeatTimeout = gateway.getConfig().path("heartbeatTimeoutSec").asInt(90);
            this.disconnected = disconnected;
        }

        public ModbusTcpClient client() {
            Peer peer = current.get();
            return peer == null || !peer.channel.isActive() ? null : peer.client;
        }

        @Override public void close() {
            synchronized (ModbusTcpServer.this) {
                if (!bindings.remove(code, this)) return;
                Peer peer = current.getAndSet(null);
                if (peer != null) peer.disconnect();
                if (bindings.isEmpty()) closeListener();
            }
        }
    }

    /** Heartbeats and binary replies may arrive split or coalesced, including during a write. */
    private final class Peer extends ByteToMessageDecoder implements ModbusTcpClient.Transport {
        private static final int MAX_HEARTBEAT = 128;
        private Channel channel;
        private InetSocketAddress address;
        private volatile boolean closing;
        private Binding binding;
        private ModbusTcpClient client;
        private long connectedAt;
        private volatile long lastHeartbeatAt;
        private ScheduledFuture<?> deadline;
        private final AtomicReference<CompletableFuture<byte[]>> pending = new AtomicReference<>();

        @Override public void channelActive(ChannelHandlerContext ctx) {
            channel = ctx.channel();
            armDeadline(10);
        }

        private void armDeadline(int seconds) {
            if (deadline != null) deadline.cancel(false);
            deadline = channel.eventLoop().schedule(this::disconnect, seconds, TimeUnit.SECONDS);
        }

        @Override protected void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
            int start = in.readerIndex();
            if (closing || !ctx.channel().isActive()) { in.skipBytes(in.readableBytes()); return; }
            if (binding == null) {
                // Prefix-free codes allow immediate identification without separators or timing guesses.
                String input = ByteBufUtil.hexDump(in, start, Math.min(in.readableBytes(), MAX_HEARTBEAT));
                var match = bindings.floorEntry(input);
                if (match != null && input.startsWith(match.getKey())) {
                    in.skipBytes(match.getValue().heartbeat.length);
                    if (!registerPeer(match.getValue())) disconnect();
                } else {
                    String next = bindings.ceilingKey(input);
                    if (next == null || !next.startsWith(input)) disconnect();
                }
                return;
            }
            if (in.readableBytes() < 2) return;
            if (in.getUnsignedShort(start) == heartbeatPrefix()) {
                byte[] expected = binding.heartbeat;
                if (in.readableBytes() < expected.length) return;
                for (byte b : expected) {
                    if (in.readByte() != b) { disconnect(); return; }
                }
                lastHeartbeatAt = System.currentTimeMillis();
                armDeadline(binding.heartbeatTimeout);
                return;
            }
            if (in.readableBytes() < 6) return;
            int length = in.getUnsignedShort(start + 4);
            if (in.getUnsignedShort(start + 2) != 0 || length < 2 || length > 254) { disconnect(); return; }
            if (in.readableBytes() < length + 6) return;
            byte[] frame = new byte[length + 6];
            in.readBytes(frame);
            CompletableFuture<byte[]> reply = pending.getAndSet(null);
            if (reply == null) disconnect();
            else reply.complete(frame);
        }

        private boolean registerPeer(Binding target) {
            address = (InetSocketAddress) channel.remoteAddress();
            client = new ModbusTcpClient(address.getAddress().getHostAddress(), address.getPort(), target.timeoutMs, this);
            connectedAt = lastHeartbeatAt = System.currentTimeMillis();
            binding = target;
            if (!target.current.compareAndSet(null, this) || bindings.get(target.code) != target) return false;
            armDeadline(target.heartbeatTimeout);
            return true;
        }

        @Override public int heartbeatPrefix() {
            return (binding.heartbeat[0] & 255) << 8 | (binding.heartbeat[1] & 255);
        }

        @Override public byte[] exchange(byte[] request, int timeoutMs) throws IOException {
            CompletableFuture<byte[]> reply = new CompletableFuture<>();
            if (closing || binding.current.get() != this || !channel.isActive() || !pending.compareAndSet(null, reply)) {
                throw new IOException("Modbus TCP 连接已失效");
            }
            channel.writeAndFlush(Unpooled.wrappedBuffer(request)).addListener(f -> {
                if (!f.isSuccess()) reply.completeExceptionally(f.cause());
            });
            try {
                return reply.get(timeoutMs, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Modbus 请求中断", e);
            } catch (TimeoutException e) {
                throw new IOException("Modbus 响应超时", e);
            } catch (ExecutionException e) {
                throw new IOException("Modbus 连接断开", e);
            } finally {
                pending.compareAndSet(reply, null);
            }
        }

        @Override public void disconnect() {
            closing = true;
            channel.close();
        }

        @Override public void channelInactive(ChannelHandlerContext ctx) throws Exception {
            if (deadline != null) deadline.cancel(false);
            CompletableFuture<byte[]> reply = pending.getAndSet(null);
            if (reply != null) reply.completeExceptionally(new IOException("Disconnected"));
            if (binding != null && binding.current.compareAndSet(this, null)) binding.disconnected.run();
            super.channelInactive(ctx);
        }

        @Override public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) { ctx.close(); }
    }
}
