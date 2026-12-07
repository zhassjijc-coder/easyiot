package com.easyiot.modbus;

import com.easyiot.common.BizException;
import com.easyiot.support.ModbusTestServer;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;

class ModbusCommandServiceTest {
    private final ModbusCommandService service = new ModbusCommandService();
    private ModbusPointMapping point(String key, int fc, ModbusDataType type) {
        return new ModbusPointMapping(key, fc, 10, 1, type, ModbusByteOrder.ABCD, null, null);
    }

    @Test void booleanHoldingRegistersUseFc06AndCoilsUseFc05() throws Exception {
        try (ModbusTestServer server = new ModbusTestServer(ModbusTestServer::normalReply)) {
            service.sendCommand("S-1", "127.0.0.1", server.port(), 1, List.of(point("running", 3, ModbusDataType.BOOL)), "setProperty", Map.of("running", true));
            assertThat(server.requests.get(0)[7] & 255).isEqualTo(6);
            assertThat(ModbusTestServer.word(server.requests.get(0), 10)).isEqualTo(1);
            service.sendCommand("S-1", "127.0.0.1", server.port(), 1, List.of(point("running", 1, ModbusDataType.BOOL)), "setProperty", Map.of("running", true));
            assertThat(server.requests.get(1)[7] & 255).isEqualTo(5);
            assertThat(ModbusTestServer.word(server.requests.get(1), 10)).isEqualTo(0xFF00);
        }
    }

    @Test void invalidLaterPropertyIsRejectedBeforeAnyEarlierPropertyCanReachTheDevice() throws Exception {
        try (ModbusTestServer server = new ModbusTestServer(ModbusTestServer::normalReply)) {
            Map<String, Object> values = new LinkedHashMap<>(); values.put("pressure", 25); values.put("unknown", 1);
            assertThatThrownBy(() -> service.sendCommand("S-1", "127.0.0.1", server.port(), 1,
                    List.of(point("pressure", 3, ModbusDataType.UINT16)), "setProperty", values)).isInstanceOf(BizException.class);
            assertThat(server.requests).isEmpty();
        }
    }

    @Test void unsupportedCommandsAndReadOnlyPointsReturnErrorsInsteadOfFakeMessageIds() {
        assertThatThrownBy(() -> service.sendCommand("S-1", "invalid", 1, 1,
                List.of(point("temperature", 3, ModbusDataType.UINT16)), "reboot", Map.of())).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.sendCommand("S-1", "invalid", 1, 1,
                List.of(point("temperature", 4, ModbusDataType.UINT16)), "setProperty", Map.of("temperature", 25))).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.sendCommand("S-1", "invalid", 1, 1,
                List.of(point("temperature", 3, ModbusDataType.UINT16)), "setProperty", Map.of("temperature", "invalid"))).isInstanceOf(BizException.class);
    }
}
