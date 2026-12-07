package com.easyiot.service;

import com.easyiot.common.BizException;
import com.easyiot.entity.IotGateway;
import com.easyiot.mapper.*;
import com.easyiot.runtime.GatewayRuntimeManager;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class GatewayServiceTest {
    private final IotGatewayMapper gateways = mock(IotGatewayMapper.class);
    private final GatewayRuntimeManager runtime = mock(GatewayRuntimeManager.class);
    private final GatewayService service = new GatewayService(gateways, mock(IotChannelMapper.class), runtime);
    private final ObjectMapper json = new ObjectMapper();

    private IotGateway existing() {
        IotGateway gateway = new IotGateway(); gateway.setId(1L); gateway.setName("Test");
        gateway.setProtocol("MODBUS_TCP"); gateway.setEnabled(true);
        gateway.setConfig(json.createObjectNode().put("host", "127.0.0.1").put("port", 502));
        when(gateways.selectById(1L)).thenReturn(gateway);
        return gateway;
    }

    @Test
    void validatesEffectiveConfigForPartialUpdates() {
        existing();
        IotGateway body = new IotGateway(); body.setProtocol("modbus_tcp");
        assertThat(service.update(1L, body).getProtocol()).isEqualTo("MODBUS_TCP");
        verify(gateways).updateById(any(IotGateway.class));
        verify(runtime).restartIfRunning(1L);
    }

    @ParameterizedTest @ValueSource(strings = {"{}", "[]", "{\"host\":\"\"}", "{\"host\":\"localhost\",\"port\":70000}", "{\"host\":\"localhost\",\"pollIntervalMs\":0}",
            "{\"host\":\"localhost\",\"timeoutMs\":0}", "{\"host\":\"localhost\",\"timeoutMs\":60001}", "{\"host\":\"localhost\",\"timeoutMs\":\"1000\"}"})
    void rejectsInvalidConfigOnlyUpdatesBeforePersistence(String config) throws Exception {
        existing();
        IotGateway body = new IotGateway(); body.setConfig(json.readTree(config));
        assertThatThrownBy(() -> service.update(1L, body)).isInstanceOf(BizException.class);
        verify(gateways, never()).updateById(any(IotGateway.class));
        verify(runtime, never()).restartIfRunning(anyLong());
    }
}
