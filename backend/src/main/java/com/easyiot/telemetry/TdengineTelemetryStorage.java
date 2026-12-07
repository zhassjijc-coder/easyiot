package com.easyiot.telemetry;

import com.easyiot.entity.Telemetry;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import java.util.List;
import java.util.Map;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "iot.telemetry.store", havingValue = "tdengine", matchIfMissing = true)
public class TdengineTelemetryStorage implements TelemetryStorage {
    private final TdengineClient client;
    private final TelemetryOutbox outbox;
    public void saveBatch(List<Telemetry> rows) {
        client.validateIngestWindow(rows);
        outbox.enqueue(rows);
    }
    public List<Telemetry> query(long deviceId, String propertyKey, long start, long end) {
        try { return client.query(deviceId, propertyKey, start, end); }
        catch (IllegalStateException e) { throw new TelemetryStorageException("时序数据库暂时不可用，请检查 TDengine 服务后重试", e); }
    }
    public long count(long start, long end) {
        try { return client.count(start, end); }
        catch (IllegalStateException e) { throw new TelemetryStorageException("时序数据库暂时不可用，请检查 TDengine 服务后重试", e); }
    }
    public void deleteDevice(long deviceId) {
        // Fail the business deletion if TDengine is unavailable. The caller's device FOR UPDATE lock
        // serializes this with ingest and delivery, preventing pending rows from resurrecting deleted history.
        // TDengine DDL cannot roll back with MySQL: a later DROP/commit failure can leave partial history
        // already removed while retaining the business device. Retrying deletion finishes the remaining work.
        try { client.deleteDevice(deviceId); }
        catch (IllegalStateException e) {
            throw new TelemetryStorageException("时序数据库暂时不可用，设备记录已保留，请恢复 TDengine 后重试删除", e);
        }
        outbox.removeDevice(deviceId);
    }
    public Map<String, Object> status() { return outbox.status(); }
}
