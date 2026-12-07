package com.easyiot.telemetry;

import com.easyiot.entity.Device;
import com.easyiot.mapper.DeviceMapper;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import java.util.List;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TelemetryOutboxWorkerTest {
    private final TelemetryOutbox outbox = mock(TelemetryOutbox.class);
    private final TdengineClient client = mock(TdengineClient.class);
    private final DeviceMapper devices = mock(DeviceMapper.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final TelemetryOutbox.Entry entry = new TelemetryOutbox.Entry(7, 11, "[]", 0, 0);
    private TelemetryOutboxWorker worker() {
        when(manager.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        when(outbox.due(anyLong(), anyInt())).thenReturn(List.of(entry), List.of());
        when(outbox.lock(7)).thenReturn(entry);
        return new TelemetryOutboxWorker(outbox, client, devices, new TelemetryOutboxProperties(), manager);
    }
    @Test void writesOnlyWhileDeviceLockIsHeldAndAcknowledgesAfterSuccessfulWrite() {
        var worker = worker();
        when(devices.selectForUpdate(11)).thenReturn(new Device());
        var rows = List.of(TdengineClientTest.row(11, "t", 1d, null, 100));
        when(outbox.decode(entry)).thenReturn(rows);
        worker.deliver();
        var order = inOrder(devices, outbox, client, manager);
        order.verify(devices).selectForUpdate(11);
        order.verify(outbox).lock(7);
        order.verify(client).write(rows);
        order.verify(outbox).remove(7);
        order.verify(manager).commit(any());
        verify(outbox, never()).failed(any(), anyLong(), anyString());
    }
    @Test void tdengineFailureRollsBackAcknowledgementAndSchedulesDurableRetry() {
        var worker = worker();
        when(devices.selectForUpdate(11)).thenReturn(new Device());
        when(outbox.decode(entry)).thenReturn(List.of());
        doThrow(new IllegalStateException("TDengine REST unavailable")).when(client).write(anyList());
        long before = System.currentTimeMillis();
        worker.deliver();
        verify(manager).rollback(any());
        verify(manager, never()).commit(any());
        verify(outbox, never()).remove(anyLong());
        var retry = org.mockito.ArgumentCaptor.forClass(Long.class);
        verify(outbox).failed(eq(entry), retry.capture(), eq("TDengine REST unavailable"));
        assertThat(retry.getValue()).isBetween(before + 5000, System.currentTimeMillis() + 5000);
    }
    @Test void concurrentlyDeletedDeviceCannotBeResurrectedByPendingTelemetry() {
        var worker = worker();
        when(devices.selectForUpdate(11)).thenReturn(null);
        worker.deliver();
        verifyNoInteractions(client);
        verify(outbox).remove(7);
    }
    @Test void aBatchAlreadyDeliveredByAnotherInstanceIsNotWrittenAgain() {
        var worker = worker();
        when(devices.selectForUpdate(11)).thenReturn(new Device());
        when(outbox.lock(7)).thenReturn(null);
        worker.deliver();
        verifyNoInteractions(client);
        verify(outbox, never()).remove(anyLong());
    }
    @Test void aSinglePollCanDrainSeveralBatchesForTheSameDeviceWithinItsBound() {
        var worker = worker();
        var second = new TelemetryOutbox.Entry(8, 11, "[]", 0, 0);
        when(outbox.due(anyLong(), anyInt())).thenReturn(List.of(entry), List.of(second), List.of());
        when(devices.selectForUpdate(11)).thenReturn(new Device());
        when(outbox.lock(8)).thenReturn(second);
        when(outbox.decode(any())).thenReturn(List.of());
        worker.deliver();
        verify(client, times(2)).write(anyList());
        verify(outbox).remove(7); verify(outbox).remove(8);
    }
}
