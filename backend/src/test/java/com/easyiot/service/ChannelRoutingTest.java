package com.easyiot.service;

import com.easyiot.common.BizException;
import com.easyiot.entity.IotChannel;
import com.easyiot.entity.IotGateway;
import com.easyiot.mapper.IotChannelMapper;
import com.easyiot.mapper.IotGatewayMapper;
import com.easyiot.runtime.GatewayRuntimeManager;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class ChannelRoutingTest {
    private final IotChannelMapper channels = mock(IotChannelMapper.class);
    private final IotGatewayMapper gateways = mock(IotGatewayMapper.class);
    private final ChannelService service = new ChannelService(channels, gateways, mock(GatewayRuntimeManager.class));

    private IotChannel binding(long id, long gatewayId, boolean enabled) {
        IotChannel channel = new IotChannel(); channel.setId(id); channel.setGatewayId(gatewayId); channel.setEnabled(enabled);
        return channel;
    }

    private void gateway(long id, boolean enabled) {
        IotGateway gateway = new IotGateway(); gateway.setId(id); gateway.setEnabled(enabled);
        when(gateways.selectById(id)).thenReturn(gateway);
    }

    @Test void disabledOlderBindingCannotHideTheOnlyActiveRoute() {
        IotChannel active = binding(2, 20, true);
        when(channels.selectList(any())).thenReturn(List.of(binding(1, 10, false), active));
        gateway(20, true);
        assertThat(service.findBySn("D-1")).isSameAs(active);
        verify(gateways, never()).selectById(10L);
    }

    @Test void multipleActiveBindingsAreRejectedInsteadOfWritingAnArbitraryGateway() {
        when(channels.selectList(any())).thenReturn(List.of(binding(1, 10, true), binding(2, 20, true)));
        gateway(10, true); gateway(20, true);
        assertThatThrownBy(() -> service.findBySn("D-1")).isInstanceOf(BizException.class).hasMessageContaining("多个");
    }

    @Test void disabledChannelCannotBecomeAnUnboundMqttFallback() {
        when(channels.selectList(any())).thenReturn(List.of(binding(1, 10, false)));
        assertThatThrownBy(() -> service.findBySn("D-1")).isInstanceOf(BizException.class).hasMessageContaining("禁用");
        verifyNoInteractions(gateways);
    }

    @Test void disabledGatewayCannotBecomeAnUnboundMqttFallback() {
        when(channels.selectList(any())).thenReturn(List.of(binding(1, 10, true)));
        gateway(10, false);
        assertThatThrownBy(() -> service.findBySn("D-1")).isInstanceOf(BizException.class).hasMessageContaining("禁用");
    }

    @Test void missingGatewayIsRejectedWhileTrulyUnboundDevicesCanStillUseMqtt() {
        when(channels.selectList(any())).thenReturn(List.of(binding(1, 10, true)));
        assertThatThrownBy(() -> service.findBySn("D-1")).isInstanceOf(BizException.class);
        when(channels.selectList(any())).thenReturn(List.of());
        assertThat(service.findBySn("D-1")).isNull();
    }
}
