package com.easyiot.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.easyiot.entity.AlarmRecord;
import com.easyiot.entity.Device;
import com.easyiot.entity.Telemetry;
import com.easyiot.mapper.AlarmRecordMapper;
import com.easyiot.mapper.DeviceMapper;
import com.easyiot.mapper.ProductMapper;
import com.easyiot.telemetry.TelemetryStorage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * 统计服务
 */
@Service
@RequiredArgsConstructor
public class StatsService {

    private final DeviceMapper deviceMapper;
    private final ProductMapper productMapper;
    private final AlarmRecordMapper alarmRecordMapper;
    private final TelemetryStorage telemetryStorage;

    public Map<String, Long> overview() {
        long now = System.currentTimeMillis();
        Long deviceTotal = deviceMapper.selectCount(null);
        Long deviceOnline = deviceMapper.selectCount(
                new LambdaQueryWrapper<Device>().eq(Device::getStatus, "ONLINE"));
        Long deviceOffline = deviceMapper.selectCount(
                new LambdaQueryWrapper<Device>().eq(Device::getStatus, "OFFLINE"));
        Long alarmActive = alarmRecordMapper.selectCount(
                new LambdaQueryWrapper<AlarmRecord>().eq(AlarmRecord::getStatus, "ACTIVE"));
        Long productCount = productMapper.selectCount(null);
        Long telemetryCount24h = telemetryStorage.count(now - 24 * 3600_000L, now);
        return Map.of(
                "deviceTotal", deviceTotal == null ? 0 : deviceTotal,
                "deviceOnline", deviceOnline == null ? 0 : deviceOnline,
                "deviceOffline", deviceOffline == null ? 0 : deviceOffline,
                "alarmActive", alarmActive == null ? 0 : alarmActive,
                "productCount", productCount == null ? 0 : productCount,
                "telemetryCount24h", telemetryCount24h == null ? 0 : telemetryCount24h);
    }
}
