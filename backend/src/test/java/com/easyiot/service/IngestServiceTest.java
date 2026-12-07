package com.easyiot.service;

import com.easyiot.telemetry.TelemetryStorage;

import com.easyiot.entity.*;
import com.easyiot.mapper.*;
import com.easyiot.state.StateStore;
import com.easyiot.websocket.RealtimePushService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class IngestServiceTest {
    @Mock DeviceMapper devices;
    @Mock TelemetryStorage telemetry;
    @Mock AlarmRuleMapper rules;
    @Mock AlarmRecordMapper records;
    @Mock ProductService products;
    @Mock StateStore state;
    @Mock RealtimePushService push;
    @InjectMocks IngestService service;

    private Device device() {
        Device d = new Device();
        d.setId(1L); d.setProductId(2L); d.setSn("TEST-1"); d.setStatus("OFFLINE"); d.setEnabled(true);
        when(devices.selectOne(any())).thenReturn(d);
        lenient().when(devices.selectForUpdate(1L)).thenReturn(d);
        return d;
    }

    private void beginTransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void cleanup() {
        TransactionSynchronizationManager.clear();
    }

    @Test
    void publishesOnlyAfterCommitAndCopiesTheInput() {
        device();
        when(rules.selectList(any())).thenReturn(List.of());
        beginTransaction();
        Map<String, Object> input = new HashMap<>(Map.of("temperature", 23));
        service.ingest("TEST-1", 100L, input);
        input.put("temperature", 99);
        verifyNoInteractions(state, push);
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        verify(state).updateValues(1, Map.of("temperature", 23));
        verify(push).pushTelemetry(1L, "TEST-1", Map.of("temperature", 23), 100);
        ArgumentCaptor<Device> touch = ArgumentCaptor.forClass(Device.class);
        verify(devices).updateById(touch.capture());
        assertThat(touch.getValue().getLastOnlineTime()).isGreaterThan(100L);
    }

    @Test
    void rollbackDoesNotPublishRealtimeStateOrAlarms() {
        device();
        AlarmRule rule = new AlarmRule();
        rule.setId(3L); rule.setPropertyKey("temperature"); rule.setOperator(">"); rule.setThreshold(20d);
        Product product = new Product(); product.setName("Test product");
        when(rules.selectList(any())).thenReturn(List.of(rule));
        when(products.requireBySn(2L)).thenReturn(product);
        when(records.selectCount(any())).thenReturn(0L);
        beginTransaction();
        service.ingest("TEST-1", null, Map.of("temperature", 23));
        verify(records).insert(any(AlarmRecord.class));
        TransactionSynchronizationManager.getSynchronizations().forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
        verifyNoInteractions(state, push);
    }

    @Test
    void databaseFailureDoesNotLeakRealtimeValues() {
        device();
        doThrow(new IllegalStateException("database unavailable")).when(telemetry).saveBatch(anyList());
        assertThatThrownBy(() -> service.ingest("TEST-1", null, Map.of("temperature", 23)))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(state, push);
    }

    @Test
    void invalidValuesAreIgnoredWhileValidValuesAreStored() {
        device(); when(rules.selectList(any())).thenReturn(List.of());
        Map<String, Object> input = new HashMap<>();
        input.put("temperature", 23); input.put("humidity", null); input.put("", 1);
        input.put("nan", Double.NaN); input.put("inf", Double.POSITIVE_INFINITY);
        service.ingest("TEST-1", null, input);
        verify(telemetry, times(1)).saveBatch(anyList());
        verify(state).updateValues(1, Map.of("temperature", 23));
    }

    @Test
    void disabledDevicesCannotBeReactivatedByTelemetryOrConnect() {
        Device d = device(); d.setEnabled(false);
        service.ingest("TEST-1", null, Map.of("temperature", 23));
        service.deviceOnline("TEST-1");
        verify(devices, never()).updateById(any(Device.class));
        verifyNoInteractions(telemetry, state, push, rules);
    }

    @Test
    void repeatedStatusEventsAreIgnored() {
        Device d = device(); d.setStatus("ONLINE");
        service.deviceOnline("TEST-1");
        verify(devices, never()).updateById(any(Device.class));
        verifyNoInteractions(push);
    }

    @Test
    void activeAlarmsAreDeduplicated() {
        device();
        AlarmRule rule = new AlarmRule(); rule.setId(3L); rule.setPropertyKey("temperature");
        rule.setOperator(">"); rule.setThreshold(20d);
        when(rules.selectList(any())).thenReturn(List.of(rule));
        when(products.requireBySn(2L)).thenReturn(new Product());
        when(records.selectCount(any())).thenReturn(1L);
        service.ingest("TEST-1", null, Map.of("temperature", 23));
        verify(records, never()).insert(any(AlarmRecord.class));
        verify(push, never()).pushAlarm(any());
    }
}
