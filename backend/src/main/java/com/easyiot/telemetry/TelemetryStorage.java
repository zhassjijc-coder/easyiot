package com.easyiot.telemetry;

import com.easyiot.entity.Telemetry;
import java.util.List;
import java.util.Map;

/** Business transactions persist a batch here; TDengine uses a durable MySQL outbox. */
public interface TelemetryStorage {
    void saveBatch(List<Telemetry> rows);
    List<Telemetry> query(long deviceId, String propertyKey, long start, long end);
    long count(long start, long end);
    /** Caller must hold the device row lock until the MySQL transaction commits. */
    void deleteDevice(long deviceId);
    Map<String, Object> status();
}
