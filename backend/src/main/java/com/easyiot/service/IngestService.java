package com.easyiot.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.easyiot.entity.AlarmRecord;
import com.easyiot.entity.AlarmRule;
import com.easyiot.entity.Device;
import com.easyiot.entity.Product;
import com.easyiot.entity.Telemetry;
import com.easyiot.mapper.AlarmRecordMapper;
import com.easyiot.mapper.AlarmRuleMapper;
import com.easyiot.mapper.DeviceMapper;
import com.easyiot.telemetry.TelemetryStorage;
import com.easyiot.state.StateStore;
import com.easyiot.websocket.RealtimePushService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 遥测接入核心服务:
 * MQTT 上报或模拟器生成 -> 更新实时状态 -> 写遥测历史 -> 匹配告警规则 -> WebSocket 推送
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IngestService {

    private final DeviceMapper deviceMapper;
    private final TelemetryStorage telemetryStorage;
    private final AlarmRuleMapper alarmRuleMapper;
    private final AlarmRecordMapper alarmRecordMapper;
    private final ProductService productService;
    private final StateStore stateStore;
    private final RealtimePushService pushService;

    /**
     * 接入一条遥测数据
     *
     * @param sn  设备 SN
     * @param ts  上报时间戳(毫秒)
     * @param data 属性键值对
     */
    @Transactional
    public void ingest(String sn, Long ts, Map<String, Object> data) {
        if (sn == null || sn.isBlank() || data == null || data.isEmpty()) {
            return;
        }
        Map<String, Object> values = new LinkedHashMap<>();
        data.forEach((key, value) -> {
            if (key != null && !key.isBlank() && value != null
                    && (!(value instanceof Number number) || Double.isFinite(number.doubleValue()))) {
                values.put(key, value);
            }
        });
        if (values.isEmpty()) {
            return;
        }
        Device device = deviceMapper.selectOne(new LambdaQueryWrapper<Device>().eq(Device::getSn, sn));
        if (device == null) {
            log.warn("telemetry from unknown device sn={}", sn);
            return;
        }
        // Ingest, outbox delivery and deletion share this lock, including across application instances.
        device = deviceMapper.selectForUpdate(device.getId());
        if (device == null) return;
        if (Boolean.FALSE.equals(device.getEnabled()) || "DISABLED".equals(device.getStatus())) {
            return;
        }
        long timestamp = ts != null ? ts : System.currentTimeMillis();
        long receivedAt = System.currentTimeMillis();

        // 0. 收到遥测即视为在线(模拟器等非 MQTT 通道同样生效)
        boolean onlineTransitioned = !"ONLINE".equals(device.getStatus());
        Device touch = new Device();
        touch.setId(device.getId());
        touch.setStatus("ONLINE");
        touch.setLastOnlineTime(receivedAt);
        deviceMapper.updateById(touch);

        // 1. 写遥测历史
        List<Telemetry> batch = new ArrayList<>();
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            Telemetry telemetry = new Telemetry();
            telemetry.setDeviceId(device.getId());
            telemetry.setPropertyKey(entry.getKey());
            if (entry.getValue() instanceof Number number) {
                telemetry.setValue(number.doubleValue());
            } else if (entry.getValue() != null) {
                telemetry.setValueStr(String.valueOf(entry.getValue()));
            }
            telemetry.setTs(timestamp);
            batch.add(telemetry);
        }
        telemetryStorage.saveBatch(batch);

        // 2. 匹配启用的告警规则
        List<AlarmRecord> alarms = evaluateAlarms(device, values);

        // 实时状态与推送仅在数据库提交成功后发布,避免回滚留下幽灵数据。
        Map<String, Object> snapshot = Collections.unmodifiableMap(values);
        Device committedDevice = device;
        afterCommit(() -> {
            stateStore.updateValues(committedDevice.getId(), snapshot);
            if (onlineTransitioned) {
                pushService.pushStatus(committedDevice.getId(), committedDevice.getSn(), "ONLINE", receivedAt);
            }
            alarms.forEach(pushService::pushAlarm);
            pushService.pushTelemetry(committedDevice.getId(), committedDevice.getSn(), snapshot, timestamp);
        });
    }

    /**
     * 设备上线(MQTT CONNECT)
     */
    public void deviceOnline(String sn) {
        updateStatus(sn, "ONLINE");
    }

    /**
     * 设备下线(MQTT DISCONNECT / 连接丢失)
     */
    public void deviceOffline(String sn) {
        updateStatus(sn, "OFFLINE");
    }

    private void updateStatus(String sn, String status) {
        if (sn == null || sn.isBlank()) {
            return;
        }
        Device device = deviceMapper.selectOne(new LambdaQueryWrapper<Device>().eq(Device::getSn, sn));
        if (device == null) {
            log.debug("device not found for sn={} on status change {}", sn, status);
            return;
        }
        if (Boolean.FALSE.equals(device.getEnabled()) || "DISABLED".equals(device.getStatus())
                || status.equals(device.getStatus())) {
            return;
        }
        Device update = new Device();
        update.setId(device.getId());
        update.setStatus(status);
        if ("ONLINE".equals(status)) {
            update.setLastOnlineTime(System.currentTimeMillis());
        }
        deviceMapper.updateById(update);

        Device fresh = deviceMapper.selectById(device.getId());
        pushService.pushStatus(fresh.getId(), fresh.getSn(), fresh.getStatus(), System.currentTimeMillis());
        log.info("device {} -> {}", sn, status);
    }

    private List<AlarmRecord> evaluateAlarms(Device device, Map<String, Object> data) {
        List<AlarmRecord> alarms = new ArrayList<>();
        List<AlarmRule> rules = alarmRuleMapper.selectList(new LambdaQueryWrapper<AlarmRule>()
                .eq(AlarmRule::getProductId, device.getProductId())
                .eq(AlarmRule::getEnabled, true));
        if (rules.isEmpty()) {
            return alarms;
        }
        Product product = productService.requireBySn(device.getProductId());
        for (AlarmRule rule : rules) {
            Object raw = data.get(rule.getPropertyKey());
            if (!(raw instanceof Number number)) {
                continue;
            }
            double value = number.doubleValue();
            if (!matches(value, rule.getOperator(), rule.getThreshold())) {
                continue;
            }
            // 同一规则 + 设备 + 属性存在未处理告警时去重
            Long active = alarmRecordMapper.selectCount(new LambdaQueryWrapper<AlarmRecord>()
                    .eq(AlarmRecord::getRuleId, rule.getId())
                    .eq(AlarmRecord::getDeviceId, device.getId())
                    .eq(AlarmRecord::getPropertyKey, rule.getPropertyKey())
                    .eq(AlarmRecord::getStatus, "ACTIVE"));
            if (active != null && active > 0) {
                continue;
            }
            AlarmRecord record = new AlarmRecord();
            record.setRuleId(rule.getId());
            record.setRuleName(rule.getName());
            record.setDeviceId(device.getId());
            record.setDeviceName(device.getName());
            record.setProductName(product.getName());
            record.setPropertyKey(rule.getPropertyKey());
            record.setValue(value);
            record.setOperator(rule.getOperator());
            record.setThreshold(rule.getThreshold());
            record.setLevel(rule.getLevel());
            record.setStatus("ACTIVE");
            record.setCreatedAt(System.currentTimeMillis());
            alarmRecordMapper.insert(record);
            log.info("alarm triggered: rule={}, device={}, value={} {} {}",
                    rule.getName(), device.getSn(), value, rule.getOperator(), rule.getThreshold());
            alarms.add(record);
        }
        return alarms;
    }

    private void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    private boolean matches(double value, String operator, Double threshold) {
        if (threshold == null || operator == null) {
            return false;
        }
        return switch (operator) {
            case ">" -> value > threshold;
            case "<" -> value < threshold;
            case ">=" -> value >= threshold;
            case "<=" -> value <= threshold;
            case "==" -> value == threshold;
            case "!=" -> value != threshold;
            default -> false;
        };
    }
}
