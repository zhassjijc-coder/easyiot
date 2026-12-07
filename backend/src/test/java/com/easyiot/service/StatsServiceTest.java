package com.easyiot.service;
import com.easyiot.telemetry.TelemetryStorage;
import com.easyiot.mapper.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
class StatsServiceTest {
    @Test void past24HourCountExcludesFutureTelemetryAndUsesExactly24Hours() {
        TelemetryStorage telemetry = mock(TelemetryStorage.class);
        when(telemetry.count(anyLong(), anyLong())).thenReturn(3L);
        StatsService service = new StatsService(mock(DeviceMapper.class), mock(ProductMapper.class), mock(AlarmRecordMapper.class), telemetry);
        assertThat(service.overview()).containsEntry("telemetryCount24h", 3L);
        ArgumentCaptor<Long> start = ArgumentCaptor.forClass(Long.class), end = ArgumentCaptor.forClass(Long.class);
        verify(telemetry).count(start.capture(), end.capture());
        assertThat(end.getValue() - start.getValue()).isEqualTo(24 * 3600_000L);
        assertThat(end.getValue()).isLessThanOrEqualTo(System.currentTimeMillis());
    }
}
