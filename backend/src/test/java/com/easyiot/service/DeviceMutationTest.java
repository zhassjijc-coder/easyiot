package com.easyiot.service;

import com.easyiot.telemetry.TelemetryStorage;

import com.easyiot.common.BizException;
import com.easyiot.entity.Device;
import com.easyiot.entity.Product;
import com.easyiot.mapper.*;
import com.easyiot.modbus.ModbusCommandService;
import com.easyiot.mqtt.*;
import com.easyiot.state.StateStore;
import com.easyiot.websocket.RealtimePushService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DeviceMutationTest {
    private final DeviceMapper devices = mock(DeviceMapper.class);
    private final ProductService products = mock(ProductService.class);
    private final StateStore state = mock(StateStore.class);
    private final CommandService commands = mock(CommandService.class);
    private final ChannelService channels = mock(ChannelService.class);
    private final RealtimePushService push = mock(RealtimePushService.class);
    private final TelemetryStorage telemetry = mock(TelemetryStorage.class);
    private final DeviceService service = new DeviceService(devices, products, telemetry, state,
            commands, mock(ModbusCommandService.class), channels, mock(IotChannelMapper.class), mock(IotGatewayMapper.class),
            new ObjectMapper(), mock(EmbeddedMqttBroker.class), push, mock(com.easyiot.modbus.ModbusTcpServer.class));

    @AfterEach
    void cleanupTransaction() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) TransactionSynchronizationManager.clearSynchronization();
    }

    private Device existing() {
        Device device = new Device(); device.setId(8L); device.setName("Device"); device.setSn("SN-8");
        device.setProductId(5L); device.setEnabled(true); device.setStatus("ONLINE");
        when(devices.selectById(8L)).thenReturn(device);
        return device;
    }

    @Test
    void validatesRequiredDeviceMetadataTopicAndProductReferenceBeforeCreation() {
        Device body = new Device();
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class);
        body.setName("Device"); body.setSn("bad/route"); body.setProductId(5L);
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class).hasMessageContaining("SN");
        body.setSn("Good-SN"); body.setProductId(null);
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class).hasMessageContaining("产品");
        body.setProductId(99L); when(products.requireBySn(99L)).thenThrow(BizException.notFound("产品"));
        assertThatThrownBy(() -> service.create(body)).isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getCode()).isEqualTo(404));
        verify(devices, never()).insert(any(Device.class));
    }

    @Test
    void invalidPartialUpdateDoesNotMutateExistingDevice() {
        Device existing = existing(); Device body = new Device(); body.setName("Changed"); body.setProductId(99L);
        when(products.requireBySn(99L)).thenThrow(BizException.notFound("产品"));
        assertThatThrownBy(() -> service.update(8L, body)).isInstanceOf(BizException.class);
        assertThat(existing.getName()).isEqualTo("Device");
        verify(devices, never()).updateById(any(Device.class));
    }

    @Test
    void disablingClearsCachedReadingsAndPushesStatusAfterCommitThenReenablingIsOffline() {
        Device existing = existing(); Device body = new Device(); body.setEnabled(false);
        TransactionSynchronizationManager.initSynchronization();
        assertThat(service.update(8L, body).getStatus()).isEqualTo("DISABLED");
        verify(state, never()).evict(8L); verifyNoInteractions(push);
        TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCommit());
        TransactionSynchronizationManager.clearSynchronization();
        verify(state).evict(8L); verify(push).pushStatus(eq(8L), eq("SN-8"), eq("DISABLED"), anyLong());
        body.setEnabled(true);
        assertThat(service.update(8L, body).getStatus()).isEqualTo("OFFLINE");
        assertThat(existing.getEnabled()).isTrue();
        verify(push).pushStatus(eq(8L), eq("SN-8"), eq("OFFLINE"), anyLong());
    }

    @Test
    void rollbackDoesNotEvictCacheOrPushDisabledStatus() {
        existing(); Device body = new Device(); body.setEnabled(false);
        TransactionSynchronizationManager.initSynchronization(); service.update(8L, body);
        TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCompletion(1));
        verifyNoInteractions(state, push);
    }

    @Test
    void rejectsMissingEmptyNullAndNonFiniteCommandInputsWithoutPublishing() {
        assertThatThrownBy(() -> service.sendCommand(8L, null, Map.of())).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.sendCommand(8L, "setProperty", Map.of())).isInstanceOf(BizException.class);
        Map<String, Object> nullValue = new HashMap<>(); nullValue.put("temperature", null);
        assertThatThrownBy(() -> service.sendCommand(8L, "setProperty", nullValue)).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.sendCommand(8L, "setProperty", Map.of("temperature", Double.NaN))).isInstanceOf(BizException.class);
        verifyNoInteractions(commands, channels, devices);
    }

    @Test
    void blocksDisabledDeviceCommandsAndKeepsValidMqttCommandsWorking() {
        Device existing = existing(); existing.setEnabled(false);
        assertThatThrownBy(() -> service.sendCommand(8L, "reboot", null)).isInstanceOf(BizException.class).hasMessageContaining("禁用");
        verifyNoInteractions(commands, channels);
        existing.setEnabled(true);
        Product product = new Product(); product.setProtocol("MQTT"); when(products.requireBySn(5L)).thenReturn(product);
        when(commands.sendCommand("SN-8", "setProperty", Map.of("temperature", 23))).thenReturn("command-id");
        assertThat(service.sendCommand(8L, "setProperty", Map.of("temperature", 23))).containsEntry("messageId", "command-id");
    }

    @Test
    void rejectsReversedTelemetryRangesAndNegativeUnlimitedPagination() {
        existing();
        assertThatThrownBy(() -> service.telemetry(8L, "temperature", 100L, 50L)).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.page(1, -1, null, null, null)).isInstanceOf(BizException.class);
    }
    @Test void unavailableHistoryStoragePreventsBusinessDeviceDeletion() {
        when(devices.selectForUpdate(8L)).thenReturn(new Device());
        doThrow(new IllegalStateException("TDengine unavailable")).when(telemetry).deleteDevice(8L);
        assertThatThrownBy(() -> service.delete(8L)).hasMessageContaining("TDengine unavailable");
        verify(devices, never()).deleteById(anyLong());
        verify(state, never()).evict(anyLong());
    }
    @Test void deletionClearsHistoryBeforeMetadataAndEvictsStateOnlyAfterCommit() {
        when(devices.selectForUpdate(8L)).thenReturn(new Device());
        TransactionSynchronizationManager.initSynchronization();
        service.delete(8L);
        var order = inOrder(devices, telemetry);
        order.verify(devices).selectForUpdate(8L);
        order.verify(telemetry).deleteDevice(8L);
        order.verify(devices).deleteById(8L);
        verify(state, never()).evict(8L);
        TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCommit());
        verify(state).evict(8L);
    }
}
