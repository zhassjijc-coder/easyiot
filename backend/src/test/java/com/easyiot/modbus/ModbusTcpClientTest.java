package com.easyiot.modbus;

import com.easyiot.support.ModbusTestServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.*;
import static com.easyiot.support.ModbusTestServer.*;

class ModbusTcpClientTest {
    @Test void configuredReadTimeoutIsUsedInsteadOfTheHardcodedDefault() throws Exception {
        var executor = java.util.concurrent.Executors.newSingleThreadExecutor();
        try (var server = new java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
            var peer = executor.submit(() -> {
                try (var socket = server.accept()) {
                    // A default 2500ms client would see EOF, rather than the configured timeout.
                    Thread.sleep(300);
                } catch (Exception e) { throw new RuntimeException(e); }
            });
            try (var client = new ModbusTcpClient("127.0.0.1", server.getLocalPort(), 60)) {
                assertThatThrownBy(() -> client.readRegisters(3, 1, 0, 1))
                        .isInstanceOf(java.net.SocketTimeoutException.class);
            }
            peer.get(2, java.util.concurrent.TimeUnit.SECONDS);
        } finally { executor.shutdownNow(); }
    }

    @ParameterizedTest @ValueSource(ints = {1, 2})
    void readsPackedBitsOverTcp(int fc) throws Exception {
        try (var server = new ModbusTestServer(ModbusTestServer::normalReply);
             var client = new ModbusTcpClient("127.0.0.1", server.port())) {
            assertThat(client.readBits(fc, 1, 0, 9)).containsExactly(true, false, true, false, true, false, true, false, true);
        }
    }

    @ParameterizedTest @ValueSource(ints = {3, 4})
    void readsRegistersOverTcp(int fc) throws Exception {
        try (var server = new ModbusTestServer(ModbusTestServer::normalReply);
             var client = new ModbusTcpClient("127.0.0.1", server.port())) {
            assertThat(client.readRegisters(fc, 1, 123, 2)).containsExactly(123, 124);
        }
    }

    @ParameterizedTest @ValueSource(ints = {0, 3, 6, 5})
    void rejectsInvalidHeaders(int index) throws Exception {
        try (var server = new ModbusTestServer(req -> {
            byte[] response = normalReply(req); response[index] ^= 1; return response;
        }); var client = new ModbusTcpClient("127.0.0.1", server.port())) {
            assertThatThrownBy(() -> client.readRegisters(3, 1, 0, 1)).isInstanceOf(IOException.class);
        }
    }

    @Test
    void rejectsShortBitPayloadWithoutArrayErrors() throws Exception {
        try (var server = new ModbusTestServer(req -> reply(req, new byte[]{1, 1, 1}));
             var client = new ModbusTcpClient("127.0.0.1", server.port())) {
            assertThatThrownBy(() -> client.readBits(1, 1, 0, 9)).isInstanceOf(IOException.class).hasMessageContaining("truncated");
        }
    }

    @Test
    void rejectsFunctionOnlyPayloadWithoutArrayErrors() throws Exception {
        try (var server = new ModbusTestServer(req -> reply(req, new byte[]{3}));
             var client = new ModbusTcpClient("127.0.0.1", server.port())) {
            assertThatThrownBy(() -> client.readRegisters(3, 1, 0, 1)).isInstanceOf(IOException.class);
        }
    }

    @Test
    void rejectsModbusExceptionResponse() throws Exception {
        try (var server = new ModbusTestServer(req -> reply(req, new byte[]{(byte) 0x83, 2}));
             var client = new ModbusTcpClient("127.0.0.1", server.port())) {
            assertThatThrownBy(() -> client.readRegisters(3, 1, 0, 1)).isInstanceOf(IOException.class).hasMessageContaining("code=2");
        }
    }

    @Test
    void reconnectsAfterMalformedResponse() throws Exception {
        AtomicInteger responses = new AtomicInteger();
        try (var server = new ModbusTestServer(req -> {
            byte[] response = normalReply(req);
            if (responses.getAndIncrement() == 0) response[6] = 2;
            return response;
        }); var client = new ModbusTcpClient("127.0.0.1", server.port())) {
            assertThatThrownBy(() -> client.readRegisters(3, 1, 0, 1)).isInstanceOf(IOException.class);
            assertThat(client.readRegisters(3, 1, 10, 1)).containsExactly(10);
        }
    }

    @Test
    void validatesAllWriteAcknowledgementsAndChunksLargeWrites() throws Exception {
        try (var server = new ModbusTestServer(ModbusTestServer::normalReply);
             var client = new ModbusTcpClient("127.0.0.1", server.port())) {
            client.writeSingleCoil(1, 10, true);
            client.writeSingleRegister(1, 11, 65535);
            client.writeMultipleRegisters(1, 20, new int[125]);
            assertThat(server.requests).hasSize(4);
            assertThat(word(server.requests.get(2), 10)).isEqualTo(120);
            assertThat(word(server.requests.get(3), 8)).isEqualTo(140);
            assertThat(word(server.requests.get(3), 10)).isEqualTo(5);
        }
    }

    @ParameterizedTest @ValueSource(ints = {5, 6, 16})
    void rejectsIncorrectWriteAcknowledgements(int fc) throws Exception {
        try (var server = new ModbusTestServer(req -> {
            byte[] response = normalReply(req); response[9] ^= 1; return response;
        }); var client = new ModbusTcpClient("127.0.0.1", server.port())) {
            assertThatThrownBy(() -> {
                if (fc == 5) client.writeSingleCoil(1, 10, true);
                else if (fc == 6) client.writeSingleRegister(1, 10, 1);
                else client.writeMultipleRegisters(1, 10, new int[]{1, 2});
            }).isInstanceOf(IOException.class).hasMessageContaining("acknowledgement");
        }
    }

    @Test
    void rejectsInvalidRequestsBeforeOpeningASocket() {
        try (var client = new ModbusTcpClient("127.0.0.1", 1)) {
            assertThatThrownBy(() -> client.readRegisters(1, 1, 0, 1)).isInstanceOf(IOException.class);
            assertThatThrownBy(() -> client.readRegisters(3, 1, 65535, 2)).isInstanceOf(IOException.class);
            assertThatThrownBy(() -> client.readBits(1, 1, -1, 1)).isInstanceOf(IOException.class);
            assertThatThrownBy(() -> client.writeSingleRegister(1, 0, 65536)).isInstanceOf(IOException.class);
            assertThatThrownBy(() -> client.writeMultipleRegisters(1, 0, new int[0])).isInstanceOf(IOException.class);
        }
    }
}
