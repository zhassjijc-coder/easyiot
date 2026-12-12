package com.easyiot.simulator;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.easyiot.entity.Device;
import com.easyiot.entity.Product;
import com.easyiot.mapper.DeviceMapper;
import com.easyiot.mapper.ProductMapper;
import com.easyiot.service.IngestService;
import com.easyiot.state.StateStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 遥测模拟器(亮点):
 * iot.simulator.enabled=true 时,每 3 秒为所有 enabled 设备按其产品物模型
 * 生成遥测数据(NUMBER 随机游走 / BOOLEAN / ENUM / STRING),直接调用 IngestService。
 * 无真实硬件即可演示遥测 -> 告警 -> WebSocket 全链路。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "iot.simulator.enabled", havingValue = "true")
@RequiredArgsConstructor
public class TelemetrySimulator {

    private final DeviceMapper deviceMapper;
    private final ProductMapper productMapper;
    private final IngestService ingestService;
    private final StateStore stateStore;
    private final ObjectMapper objectMapper;

    private volatile boolean ready = false;

    @Async
    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        this.ready = true;
        log.info("telemetry simulator enabled, generating data every 3 seconds");
    }

    @Scheduled(fixedDelayString = "${iot.simulator.interval-ms:3000}")
    public void simulate() {
        if (!ready) {
            return;
        }
        List<Device> devices = deviceMapper.selectList(
                new LambdaQueryWrapper<Device>().eq(Device::getEnabled, true));
        for (Device device : devices) {
            try {
                simulateOne(device);
            } catch (Exception e) {
                log.warn("simulate for device {} failed: {}", device.getSn(), e.getMessage());
            }
        }
    }

    private void simulateOne(Device device) {
        Product product = productMapper.selectById(device.getProductId());
        if (product == null || product.getPropertiesJson() == null || product.getPropertiesJson().isBlank()) {
            return;
        }
        // MODBUS_TCP 产品设备由网关轮询采集,模拟器不生成(否则会覆盖真实读数并干扰离线判定)
        if (com.easyiot.entity.IotGateway.isModbus(product.getProtocol())) {
            return;
        }
        JsonNode properties;
        try {
            properties = objectMapper.readTree(product.getPropertiesJson());
        } catch (Exception e) {
            log.warn("invalid product properties for {}: {}", product.getCode(), e.getMessage());
            return;
        }
        Map<String, Object> previous = stateStore.getValues(device.getId());
        Map<String, Object> values = new HashMap<>();
        for (JsonNode prop : properties) {
            // 兼容 propertyKey(契约)与 key(历史种子数据)两种字段名
            String key = prop.hasNonNull("propertyKey")
                    ? prop.get("propertyKey").asText()
                    : prop.path("key").asText();
            if (key.isEmpty()) {
                continue;
            }
            values.put(key, generateValue(prop, previous.get(key)));
        }
        if (!values.isEmpty()) {
            ingestService.ingest(device.getSn(), System.currentTimeMillis(), values);
        }
    }

    private Object generateValue(JsonNode prop, Object previous) {
        String dataType = prop.path("dataType").asText("NUMBER").toUpperCase();
        double min = prop.hasNonNull("min") ? prop.get("min").asDouble() : 0;
        double max = prop.hasNonNull("max") ? prop.get("max").asDouble() : 100;
        return switch (dataType) {
            case "NUMBER" -> round1(randomWalk(previous, min, max));
            case "BOOLEAN" -> ThreadLocalRandom.current().nextBoolean();
            case "ENUM" -> {
                JsonNode enumValues = prop.get("enumValues");
                if (enumValues != null && enumValues.isArray() && !enumValues.isEmpty()) {
                    yield enumValues.get(ThreadLocalRandom.current().nextInt(enumValues.size())).asText();
                }
                yield "UNKNOWN";
            }
            default -> "S-" + ThreadLocalRandom.current().nextInt(1000, 9999);
        };
    }

    /**
     * 随机游走: 以上次值为基准小幅波动,并夹在 [min, max] 区间
     */
    private double randomWalk(Object previous, double min, double max) {
        double base = (previous instanceof Number n) ? n.doubleValue() : (min + max) / 2;
        double step = (max - min) * 0.08;
        double next = base + ThreadLocalRandom.current().nextDouble(-step, step);
        return Math.max(min, Math.min(max, next));
    }

    private double round1(double v) {
        return Math.round(v * 10) / 10.0;
    }
}
