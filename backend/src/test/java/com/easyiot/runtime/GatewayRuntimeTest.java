package com.easyiot.runtime;

import org.junit.jupiter.api.Test;
import java.util.HashMap;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;

class GatewayRuntimeTest {
    @Test void partialUpdatesAreMergedAndCannotBeMutatedByTheCaller() {
        GatewayRuntime runtime = new GatewayRuntime(1L); runtime.markRunning();
        runtime.syncChannels(Map.of(2L, new String[]{"Sensor", "S-1"}));
        Map<String, Object> first = new HashMap<>(Map.of("temperature", 26));
        runtime.recordValues(2L, first, 100); first.put("temperature", 99);
        runtime.recordValues(2L, Map.of("humidity", 65), 200);
        assertThat(runtime.getChannels().get(2L).getLastValue()).containsExactlyInAnyOrderEntriesOf(Map.of("temperature", 26, "humidity", 65));
    }

    @Test void renamedChannelKeepsValuesWhileRebindingDeviceClearsOldDeviceValues() {
        GatewayRuntime runtime = new GatewayRuntime(1L);
        runtime.syncChannels(Map.of(2L, new String[]{"Sensor", "S-1"})); runtime.recordValues(2L, Map.of("temperature", 26), 100);
        runtime.syncChannels(Map.of(2L, new String[]{"Renamed", "S-1"}));
        assertThat(runtime.getChannels().get(2L).getName()).isEqualTo("Renamed");
        assertThat(runtime.getChannels().get(2L).getLastValue()).containsEntry("temperature", 26);
        runtime.syncChannels(Map.of(2L, new String[]{"Other device", "S-2"}));
        assertThat(runtime.getChannels().get(2L).getDeviceSn()).isEqualTo("S-2");
        assertThat(runtime.getChannels().get(2L).getLastValue()).isEmpty();
    }

    @Test void stoppedRuntimeCannotBeResurrectedByALatePollCallback() {
        GatewayRuntime runtime = new GatewayRuntime(1L); runtime.markRunning(); runtime.markStopped();
        assertThat(runtime.markSuccess(100)).isFalse(); assertThat(runtime.markFailure(1)).isFalse();
        assertThat(runtime.getStatus()).isEqualTo("STOPPED");
        assertThat(runtime.getSuccessCount()).isZero(); assertThat(runtime.getFailCount()).isZero();
    }

    @Test void aFailureStreakTriggersOfflineOnceAndSuccessResetsTheStreak() {
        GatewayRuntime runtime = new GatewayRuntime(1L); runtime.markRunning();
        assertThat(runtime.markFailure(3)).isFalse(); assertThat(runtime.markFailure(3)).isFalse();
        assertThat(runtime.markFailure(3)).isTrue(); assertThat(runtime.markFailure(3)).isFalse();
        runtime.markError("offline"); assertThat(runtime.markSuccess(100)).isTrue();
        assertThat(runtime.getLastError()).isNull(); assertThat(runtime.getConsecutiveFails()).isZero();
    }
}
