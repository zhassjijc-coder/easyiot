package com.easyiot.telemetry;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.easyiot.entity.Telemetry;
import com.easyiot.mapper.TelemetryMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import java.util.List;
import java.util.Map;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "iot.telemetry.store", havingValue = "mysql")
public class MySqlTelemetryStorage implements TelemetryStorage {
    private final TelemetryMapper mapper;
    public void saveBatch(List<Telemetry> rows) { rows.forEach(mapper::insert); }
    public List<Telemetry> query(long deviceId, String propertyKey, long start, long end) {
        var query = new LambdaQueryWrapper<Telemetry>().eq(Telemetry::getDeviceId, deviceId)
                .ge(Telemetry::getTs, start).le(Telemetry::getTs, end).orderByAsc(Telemetry::getTs);
        if (StringUtils.hasText(propertyKey)) query.eq(Telemetry::getPropertyKey, propertyKey);
        return mapper.selectList(query);
    }
    public long count(long start, long end) {
        Long count = mapper.selectCount(new LambdaQueryWrapper<Telemetry>()
                .ge(Telemetry::getTs, start).le(Telemetry::getTs, end));
        return count == null ? 0 : count;
    }
    public void deleteDevice(long deviceId) {
        mapper.delete(new LambdaQueryWrapper<Telemetry>().eq(Telemetry::getDeviceId, deviceId));
    }
    public Map<String, Object> status() { return Map.of("store", "mysql", "pendingBatches", 0); }
}
