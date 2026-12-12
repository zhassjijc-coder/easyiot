package com.easyiot.service;

import com.easyiot.telemetry.TelemetryStorage;

import com.easyiot.common.BizException;
import com.easyiot.entity.*;
import com.easyiot.mapper.*;
import com.easyiot.modbus.ModbusCommandService;
import com.easyiot.mqtt.*;
import com.easyiot.state.StateStore;
import com.easyiot.websocket.RealtimePushService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class CommandRoutingTest {
    private final DeviceMapper devices = mock(DeviceMapper.class);
    private final ChannelService channels = mock(ChannelService.class);
    private final IotGatewayMapper gateways = mock(IotGatewayMapper.class);
    private final CommandService mqtt = mock(CommandService.class);
    private final ModbusCommandService modbus = mock(ModbusCommandService.class);
    private final ObjectMapper json = new ObjectMapper();
    private final DeviceService service = new DeviceService(devices, mock(ProductService.class), mock(TelemetryStorage.class),
            mock(StateStore.class), mqtt, modbus, channels, mock(IotChannelMapper.class), gateways,
            json, mock(EmbeddedMqttBroker.class), mock(RealtimePushService.class), mock(com.easyiot.modbus.ModbusTcpServer.class));

    private IotChannel boundDevice(boolean enabled) {
        Device device = new Device(); device.setId(1L); device.setSn("D-1"); device.setProductId(2L);
        device.setStatus("ONLINE"); device.setEnabled(true); when(devices.selectById(1L)).thenReturn(device);
        IotChannel channel = new IotChannel(); channel.setGatewayId(3L); channel.setEnabled(enabled);
        when(channels.findBySn("D-1")).thenReturn(channel);
        return channel;
    }

    @Test void disabledBindingDoesNotPublishToEmbeddedBroker() {
        boundDevice(false);
        assertThatThrownBy(() -> service.sendCommand(1L, "setProperty", Map.of("t", 12)))
                .isInstanceOf(BizException.class).hasMessageContaining("禁用");
        verifyNoInteractions(mqtt, modbus);
    }

    @Test void gatewayDisabledDuringRouteLookupDoesNotFallBackToEmbeddedBroker() {
        boundDevice(true);
        IotGateway gateway = new IotGateway(); gateway.setEnabled(false); when(gateways.selectById(3L)).thenReturn(gateway);
        assertThatThrownBy(() -> service.sendCommand(1L, "reboot", null)).isInstanceOf(BizException.class);
        verifyNoInteractions(mqtt, modbus);
    }

    @Test void gatewayTimeoutIsUsedForModbusWrites() throws Exception {
        IotChannel channel = boundDevice(true);
        channel.setPointsJson("[{\"propertyKey\":\"t\",\"functionCode\":3,\"registerAddress\":1}]");
        IotGateway gateway = new IotGateway(); gateway.setEnabled(true); gateway.setProtocol("MODBUS_TCP");
        gateway.setConfig(json.readTree("{\"host\":\"127.0.0.1\",\"port\":502,\"unitId\":7,\"timeoutMs\":7200}"));
        when(gateways.selectById(3L)).thenReturn(gateway);
        when(modbus.sendCommand(eq("D-1"), eq("127.0.0.1"), eq(502), eq(7), anyList(), eq("setProperty"), anyMap(), eq(7200)))
                .thenReturn(Map.of("messageId", "modbus-command"));
        assertThat(service.sendCommand(1L, "setProperty", Map.of("t", 12))).containsEntry("messageId", "modbus-command");
        verifyNoInteractions(mqtt);
    }
}
