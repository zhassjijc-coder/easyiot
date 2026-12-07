package com.easyiot.service;

import com.easyiot.common.BizException;
import com.easyiot.entity.IotChannel;
import com.easyiot.entity.IotGateway;
import com.easyiot.mapper.IotChannelMapper;
import com.easyiot.mapper.IotGatewayMapper;
import com.easyiot.runtime.GatewayRuntimeManager;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class ChannelServiceTest {
    private final IotChannelMapper channels = mock(IotChannelMapper.class);
    private final IotGatewayMapper gateways = mock(IotGatewayMapper.class);
    private final GatewayRuntimeManager runtime = mock(GatewayRuntimeManager.class);
    private final ChannelService service = new ChannelService(channels, gateways, runtime);
    private final ObjectMapper json = new ObjectMapper();

    private IotChannel channel(String protocol) {
        IotGateway gateway = new IotGateway(); gateway.setId(1L); gateway.setProtocol(protocol);
        when(gateways.selectById(1L)).thenReturn(gateway);
        IotChannel channel = new IotChannel(); channel.setId(2L); channel.setGatewayId(1L);
        channel.setName("采集通道"); channel.setDeviceSn("SENSOR-1"); channel.setPoints(json.createArrayNode());
        when(channels.selectById(2L)).thenReturn(channel);
        doAnswer(invocation -> { invocation.<IotChannel>getArgument(0).setId(2L); return 1; })
                .when(channels).insert(any(IotChannel.class));
        return channel;
    }

    @Test void updatesRejectBlankNamesAndInvalidPointsBeforeSavingOrRestarting() throws Exception {
        channel("MQTT"); IotChannel body = new IotChannel(); body.setName(" ");
        assertThatThrownBy(() -> service.update(2L, body)).isInstanceOf(BizException.class);
        channel("MQTT"); body.setName("Valid"); body.setPoints(json.readTree("{}"));
        assertThatThrownBy(() -> service.update(2L, body)).isInstanceOf(BizException.class);
        verify(channels, never()).updateById(any(IotChannel.class));
        verify(runtime, never()).restartIfRunning(anyLong());
    }

    @Test void updatedPointsAreReturnedAndPersistedWithTheSameContent() throws Exception {
        IotChannel exists = channel("MQTT");
        exists.setPoints(json.readTree("[{\"propertyKey\":\"old\",\"path\":\"data.old\"}]"));
        IotChannel body = new IotChannel(); body.setPoints(json.readTree("[{\"propertyKey\":\"temperature\",\"path\":\"data.temperature\",\"dataType\":\"NUMBER\"}]"));
        IotChannel result = service.update(2L, body);
        assertThat(result.getPoints()).isEqualTo(body.getPoints());
        assertThat(json.readTree(result.getPointsJson())).isEqualTo(body.getPoints());
        verify(runtime).restartIfRunning(1L);
    }

    @Test void duplicateKeysAndUnreadableModbusMappingsCannotBeSaved() throws Exception {
        IotChannel duplicate = channel("MQTT");
        duplicate.setPoints(json.readTree("[{\"propertyKey\":\"t\",\"path\":\"data.a\"},{\"propertyKey\":\"t\",\"path\":\"data.b\"}]"));
        assertThatThrownBy(() -> service.create(1L, duplicate)).isInstanceOf(BizException.class);
        IotChannel shortFloat = channel("MODBUS_TCP");
        shortFloat.setPoints(json.readTree("[{\"propertyKey\":\"t\",\"functionCode\":3,\"registerAddress\":0,\"modbusDataType\":\"FLOAT32\",\"registerLength\":1}]"));
        assertThatThrownBy(() -> service.create(1L, shortFloat)).isInstanceOf(BizException.class);
        verify(channels, never()).insert(any(IotChannel.class));
    }

    @Test void emptyMqttPointsKeepPassthroughSupported() {
        IotChannel channel = channel("MQTT");
        when(channels.insert(any(IotChannel.class))).thenAnswer(invocation -> {
            ((IotChannel) invocation.getArgument(0)).setId(2L);
            return 1;
        });
        assertThatCode(() -> service.create(1L, channel)).doesNotThrowAnyException();
        verify(channels).insert(any(IotChannel.class));
    }
}
