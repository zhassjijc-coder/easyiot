package com.easyiot.support;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;

/** 一个真实 TCP 从站,可注入畸形帧;仅绑定回环随机端口。 */
public class ModbusTestServer implements AutoCloseable {
    private final ServerSocket server;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final List<Socket> sockets = new CopyOnWriteArrayList<>();
    public final List<byte[]> requests = new CopyOnWriteArrayList<>();
    private final Future<?> task;

    public ModbusTestServer(Function<byte[], byte[]> responder) throws IOException {
        server = new ServerSocket(0, 10, InetAddress.getLoopbackAddress());
        task = executor.submit(() -> {
            while (!server.isClosed()) {
                try (Socket socket = server.accept()) {
                    sockets.add(socket);
                    socket.setSoTimeout(5000);
                    DataInputStream in = new DataInputStream(socket.getInputStream());
                    while (!socket.isClosed()) {
                        byte[] header = new byte[7];
                        try { in.readFully(header); } catch (EOFException e) { break; }
                        int length = word(header, 4);
                        byte[] request = Arrays.copyOf(header, 6 + length);
                        in.readFully(request, 7, length - 1);
                        requests.add(request);
                        byte[] response = responder.apply(request);
                        // 分两次发送以覆盖 TCP 拆包。
                        socket.getOutputStream().write(response, 0, Math.min(7, response.length));
                        socket.getOutputStream().flush();
                        if (response.length > 7) {
                            socket.getOutputStream().write(response, 7, response.length - 7);
                            socket.getOutputStream().flush();
                        }
                    }
                } catch (IOException e) {
                    if (!server.isClosed()) throw new UncheckedIOException(e);
                }
            }
        });
    }

    public int port() { return server.getLocalPort(); }
    public static int word(byte[] bytes, int index) { return (bytes[index] & 255) << 8 | (bytes[index + 1] & 255); }

    public static byte[] reply(byte[] request, byte[] pdu) {
        byte[] response = Arrays.copyOf(request, 7 + pdu.length);
        response[4] = (byte) ((pdu.length + 1) >> 8); response[5] = (byte) (pdu.length + 1);
        System.arraycopy(pdu, 0, response, 7, pdu.length);
        return response;
    }

    public static byte[] normalReply(byte[] request) {
        int fc = request[7] & 255;
        int count = word(request, 10);
        if (fc == 1 || fc == 2) {
            byte[] pdu = new byte[2 + (count + 7) / 8]; pdu[0] = (byte) fc; pdu[1] = (byte) (pdu.length - 2);
            Arrays.fill(pdu, 2, pdu.length, (byte) 0x55);
            return reply(request, pdu);
        }
        if (fc == 3 || fc == 4) {
            byte[] pdu = new byte[2 + count * 2]; pdu[0] = (byte) fc; pdu[1] = (byte) (count * 2);
            for (int i = 0; i < count; i++) {
                int value = word(request, 8) + i;
                pdu[2 + i * 2] = (byte) (value >> 8); pdu[3 + i * 2] = (byte) value;
            }
            return reply(request, pdu);
        }
        return reply(request, Arrays.copyOfRange(request, 7, 12));
    }

    @Override public void close() throws Exception {
        server.close();
        for (Socket socket : sockets) socket.close();
        executor.shutdownNow();
        try { task.get(5, TimeUnit.SECONDS); }
        catch (ExecutionException e) { throw new AssertionError("test server failed", e.getCause()); }
    }
}
