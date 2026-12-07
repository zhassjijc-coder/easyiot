package com.easyiot.state;

import org.junit.jupiter.api.Test;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.IntStream;
import static org.assertj.core.api.Assertions.*;

class InMemoryStateStoreTest {
    private final InMemoryStateStore store = new InMemoryStateStore();

    @Test
    void ignoresNullsAndKeepsTheLastKnownValue() {
        store.updateValues(1, Map.of("temperature", 23));
        Map<String, Object> update = new HashMap<>();
        update.put("temperature", null);
        update.put(null, 99);
        update.put("humidity", 60);
        store.updateValues(1, update);
        assertThat(store.getValues(1)).containsExactlyInAnyOrderEntriesOf(Map.of("temperature", 23, "humidity", 60));
    }

    @Test
    void exposesImmutableStableSnapshots() {
        store.updateValues(1, Map.of("temperature", 23));
        Map<String, Object> snapshot = store.getValues(1);
        store.updateValues(1, Map.of("temperature", 24));
        assertThat(snapshot).containsEntry("temperature", 23);
        assertThatThrownBy(() -> snapshot.put("temperature", 99)).isInstanceOf(UnsupportedOperationException.class);
        store.evict(1);
        assertThat(store.getValues(1)).isEmpty();
    }

    @Test
    void concurrentUpdatesDoNotLoseProperties() {
        IntStream.range(0, 200).parallel().forEach(i -> store.updateValues(1, Map.of("p" + i, i)));
        assertThat(store.getValues(1)).hasSize(200);
    }
}
