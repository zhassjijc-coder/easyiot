package com.easyiot.service;

import com.easyiot.telemetry.TelemetryStorage;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.easyiot.entity.Device;
import com.easyiot.entity.Product;
import com.easyiot.mapper.*;
import com.easyiot.modbus.ModbusCommandService;
import com.easyiot.mqtt.*;
import com.easyiot.state.StateStore;
import com.easyiot.websocket.RealtimePushService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

@ExtendWith(MockitoExtension.class)
class DeviceServiceTest {
    @Mock DeviceMapper devices;
    @Mock ProductService products;
    @Mock TelemetryStorage telemetry;
    @Mock StateStore state;
    @Mock CommandService commands;
    @Mock ModbusCommandService modbus;
    @Mock ChannelService channels;
    @Mock IotChannelMapper channelMapper;
    @Mock IotGatewayMapper gateways;
    @Mock ObjectMapper json;
    @Mock EmbeddedMqttBroker broker;
    @Mock RealtimePushService push;
    @InjectMocks DeviceService service;

    @Test
    void devicePageFetchesProductsOnceAndPreservesProperties() {
        Device a = new Device(); a.setId(1L); a.setSn("A"); a.setProductId(10L);
        Device b = new Device(); b.setId(2L); b.setSn("B"); b.setProductId(10L);
        Device c = new Device(); c.setId(3L); c.setSn("C"); c.setProductId(20L);
        Page<Device> page = new Page<>(1, 10); page.setRecords(List.of(a, b, c)); page.setTotal(3);
        when(devices.selectPage(any(Page.class), any())).thenReturn(page);
        Product p = new Product(); p.setId(10L);
        when(products.getByIds(Set.of(10L, 20L))).thenReturn(Map.of(10L, p));
        when(channelMapper.selectList(any())).thenReturn(List.of());
        var result = service.page(1, 10, null, null, null);
        assertThat(result.getRecords()).hasSize(3);
        assertThat(a.getProduct()).isSameAs(p);
        assertThat(b.getProduct()).isSameAs(p);
        assertThat(c.getProduct()).isNull();
        verify(products, times(1)).getByIds(any());
        verify(products, never()).requireBySn(any());
    }
}
