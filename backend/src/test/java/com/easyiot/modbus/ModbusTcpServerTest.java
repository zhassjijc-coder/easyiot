package com.easyiot.modbus;

import com.easyiot.entity.IotGateway;
import com.easyiot.support.ModbusTestServer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

class ModbusTcpServerTest {
    private final ModbusTcpServer server = new ModbusTcpServer("127.0.0.1", 0);

    @AfterEach void shutdown() { server.shutdown(); }

    private ModbusTcpServer.Binding register(long id, String text, int heartbeatTimeout) {
        IotGateway gateway = new IotGateway();
        gateway.setId(id);
        gateway.setReverseCode(HexFormat.of().formatHex(text.getBytes(StandardCharsets.US_ASCII)));
        gateway.setConfig(new ObjectMapper().createObjectNode().put("heartbeatTimeoutSec", heartbeatTimeout));
        return server.register(gateway, 800, () -> {});
    }

    private Socket connect(String heartbeat) throws IOException {
        Socket socket = new Socket("127.0.0.1", server.port());
        socket.setSoTimeout(3000);
        send(socket, heartbeat);
        return socket;
    }

    private void send(Socket socket, String text) throws IOException {
        socket.getOutputStream().write(text.getBytes(StandardCharsets.US_ASCII));
    }

    @Test void separateDevicesBehindOneIpCanReconnectWithoutEvictingActivePeers() throws Exception {
        var a = register(1, "GW01", 30);
        var b = register(2, "GW02", 30);
        try (Socket first = connect("GW"); Socket second = connect("GW02GW02")) {
            send(first, "01");
            await().until(() -> a.client() != null && b.client() != null);
            var firstClient = a.client();
            assertThat(b.client()).isNotSameAs(firstClient);
            try (Socket duplicate = connect("GW01"); Socket unknown = connect("UNKNOWN")) {
                assertThat(duplicate.getInputStream().read()).isEqualTo(-1);
                assertThat(unknown.getInputStream().read()).isEqualTo(-1);
            }
            assertThat(a.client()).isSameAs(firstClient);
            b.close();
            assertThat(second.getInputStream().read()).isEqualTo(-1);
            assertThat(a.client()).isSameAs(firstClient);
        }
        await().until(() -> a.client() == null);
        try (Socket reconnected = connect("GW01")) {
            await().until(() -> a.client() != null);
            a.close();
            assertThat(reconnected.getInputStream().read()).isEqualTo(-1);
            assertThat(server.port()).isZero();
        }
    }

    @Test void heartbeatsAndSplitRepliesAreDemultiplexedDuringConcurrentReadAndWrite() throws Exception {
        var binding = register(1, "\0\1", 30);
        try (Socket socket = connect("\0\1")) {
            await().until(() -> binding.client() != null);
            var client = binding.client();
            var pool = Executors.newFixedThreadPool(2);
            try {
                Future<int[]> read = pool.submit(() -> client.readRegisters(3, 1, 42, 1));
                byte[] req = socket.getInputStream().readNBytes(12);
                assertThat(ModbusTestServer.word(req, 0)).isEqualTo(2);
                var write = pool.submit(() -> { client.writeSingleRegister(1, 42, 98); return true; });
                send(socket, "\0\1\0\1");
                byte[] reply = ModbusTestServer.normalReply(req);
                socket.getOutputStream().write(reply, 0, 3);
                socket.getOutputStream().write(reply, 3, reply.length - 3);
                assertThat(read.get(2, TimeUnit.SECONDS)).containsExactly(42);
                byte[] next = socket.getInputStream().readNBytes(12);
                assertThat(next[7]).isEqualTo((byte) 6);
                socket.getOutputStream().write(next);
                assertThat(write.get(2, TimeUnit.SECONDS)).isTrue();
            } finally {
                pool.shutdownNow();
            }
        }
    }

    @Test void timeoutClosesSessionAndLateRepliesCannotReachNewRequests() throws Exception {
        var binding = register(1, "GW01", 30);
        try (Socket socket = connect("GW01")) {
            await().until(() -> binding.client() != null);
            var client = binding.client();
            assertThatThrownBy(() -> client.readRegisters(3, 1, 0, 1)).isInstanceOf(IOException.class);
            assertThat(socket.getInputStream().readNBytes(12)).hasSize(12);
            assertThat(socket.getInputStream().read()).isEqualTo(-1);
            await().until(() -> binding.client() == null);
        }
    }

    @Test void invalidLengthAndExpiredHeartbeatDisconnect() throws Exception {
        var binding = register(1, "GW01", 1);
        try (Socket socket = connect("GW01")) {
            await().until(() -> binding.client() != null);
            socket.getOutputStream().write(new byte[]{0, 3, 0, 0, 1, 0});
            assertThat(socket.getInputStream().read()).isEqualTo(-1);
        }
        await().until(() -> binding.client() == null);
        try (Socket socket = connect("GW01")) {
            await().until(() -> binding.client() != null);
            assertThat(socket.getInputStream().read()).isEqualTo(-1);
            await().until(() -> binding.client() == null);
        }
    }
}
