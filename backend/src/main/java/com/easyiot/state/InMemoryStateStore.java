package com.easyiot.state;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.HashMap;
import java.util.Collections;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存版实时状态存储: deviceId -> (propertyKey -> value)
 */
@Component
@ConditionalOnProperty(name = "iot.state-store", havingValue = "memory", matchIfMissing = true)
public class InMemoryStateStore implements StateStore {

    private final Map<Long, Map<String, Object>> store = new ConcurrentHashMap<>();

    @Override
    public void updateValues(long deviceId, Map<String, Object> values) {
        store.compute(deviceId, (id, previous) -> {
            Map<String, Object> latest = previous == null ? new HashMap<>() : new HashMap<>(previous);
            values.forEach((key, value) -> {
                if (key != null && value != null) {
                    latest.put(key, value);
                }
            });
            return Collections.unmodifiableMap(latest);
        });
    }

    @Override
    public Map<String, Object> getValues(long deviceId) {
        return store.getOrDefault(deviceId, Map.of());
    }

    @Override
    public void evict(long deviceId) {
        store.remove(deviceId);
    }
}
