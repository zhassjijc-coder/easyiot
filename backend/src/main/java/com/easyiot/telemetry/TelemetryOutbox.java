package com.easyiot.telemetry;

import com.easyiot.entity.Telemetry;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.util.List;
import java.util.Map;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "iot.telemetry.store", havingValue = "tdengine", matchIfMissing = true)
public class TelemetryOutbox {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public record Entry(long id, long deviceId, String payload, int attempts, long nextAttemptAt) { }
    public void enqueue(List<Telemetry> rows) {
        if (rows.isEmpty()) return;
        long deviceId = rows.get(0).getDeviceId();
        for (Telemetry row : rows) {
            TdengineClient.validate(row);
            if (row.getDeviceId() != deviceId) throw new IllegalArgumentException("One outbox batch must belong to one device");
        }
        try {
            jdbc.update("INSERT INTO iot_telemetry_outbox (device_id,payload,created_at,next_attempt_at) VALUES (?,?,?,0)",
                    deviceId, json.writeValueAsString(rows), System.currentTimeMillis());
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalArgumentException("Telemetry batch cannot be serialized", e);
        }
    }
    public List<Entry> due(long now, int limit) {
        // Only the oldest pending batch of each device is eligible. Failed devices do not block healthy ones,
        // and retries never overwrite a newer batch for the same millisecond/key with an older value.
        return jdbc.query("SELECT o.id,o.device_id,o.payload,o.attempts,o.next_attempt_at FROM iot_telemetry_outbox o "
                        + "WHERE o.next_attempt_at <= ? AND NOT EXISTS (SELECT 1 FROM iot_telemetry_outbox p "
                        + "WHERE p.device_id=o.device_id AND p.id<o.id) ORDER BY o.id LIMIT ?",
                (rs, n) -> new Entry(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getInt(4), rs.getLong(5)), now, limit);
    }
    public Entry lock(long id) {
        var rows = jdbc.query("SELECT id,device_id,payload,attempts,next_attempt_at FROM iot_telemetry_outbox WHERE id=? FOR UPDATE",
                (rs, n) -> new Entry(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getInt(4), rs.getLong(5)), id);
        return rows.isEmpty() ? null : rows.get(0);
    }
    public List<Telemetry> decode(Entry entry) {
        try { return json.readValue(entry.payload(), new TypeReference<List<Telemetry>>() {}); }
        catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalStateException("Invalid persisted telemetry batch", e); }
    }
    public void remove(long id) { jdbc.update("DELETE FROM iot_telemetry_outbox WHERE id=?", id); }
    public void removeDevice(long deviceId) { jdbc.update("DELETE FROM iot_telemetry_outbox WHERE device_id=?", deviceId); }
    public void failed(Entry entry, long retryAt, String message) {
        String safe = message == null ? "TDengine write failed" : message.substring(0, Math.min(512, message.length()));
        jdbc.update("UPDATE iot_telemetry_outbox SET attempts=attempts+1,next_attempt_at=?,last_error=? WHERE id=?",
                retryAt, safe, entry.id());
    }
    public Map<String, Object> status() {
        Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("store", "tdengine");
        result.putAll(jdbc.queryForMap("SELECT COUNT(*) AS pendingBatches, COALESCE(SUM(attempts>0),0) AS failedBatches, "
                + "COALESCE(MIN(created_at),0) AS oldestPendingAt FROM iot_telemetry_outbox"));
        return result;
    }
}
