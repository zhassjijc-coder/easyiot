package com.easyiot.telemetry;

import com.easyiot.common.BizException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TdengineTelemetryStorageTest {
    @Test void invalidDeviceTimestampsNeverEnterTheOutboxAndDoNotBlockTheNextValidBatch() {
        var outbox = mock(TelemetryOutbox.class);
        var client = new TdengineClient(new TdengineProperties(), new ObjectMapper());
        var storage = new TdengineTelemetryStorage(client, outbox);
        long now = System.currentTimeMillis();
        for (long invalid : new long[] {0, now / 1000, now - 366L * 86_400_000, now + 2 * 86_400_000L, Long.MAX_VALUE}) {
            assertThatThrownBy(() -> storage.saveBatch(List.of(TdengineClientTest.row(1, "t", 1d, null, invalid))))
                    .isInstanceOf(BizException.class).hasMessageContaining("毫秒");
        }
        verifyNoInteractions(outbox);
        var rows = List.of(TdengineClientTest.row(1, "t", 2d, null, now));
        storage.saveBatch(rows);
        verify(outbox).enqueue(rows);
    }
    @Test void failedTdengineDeletionRetainsPendingBatchesForRetryAndReturnsActionableError() {
        var outbox = mock(TelemetryOutbox.class);
        var client = mock(TdengineClient.class);
        var storage = new TdengineTelemetryStorage(client, outbox);
        doThrow(new IllegalStateException("TDengine REST HTTP 503")).when(client).deleteDevice(1);
        assertThatThrownBy(() -> storage.deleteDevice(1)).isInstanceOf(TelemetryStorageException.class)
                .hasMessageContaining("设备记录已保留");
        verify(outbox, never()).removeDevice(anyLong());
    }
}
