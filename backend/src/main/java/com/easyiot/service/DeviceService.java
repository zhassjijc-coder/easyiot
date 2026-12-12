package com.easyiot.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.easyiot.common.BizException;
import com.easyiot.common.RequestValidation;
import com.easyiot.websocket.RealtimePushService;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.easyiot.common.PageVO;
import com.easyiot.entity.Device;
import com.easyiot.entity.IotChannel;
import com.easyiot.entity.IotGateway;
import com.easyiot.entity.Product;
import com.easyiot.entity.Telemetry;
import com.easyiot.mapper.DeviceMapper;
import com.easyiot.mapper.IotChannelMapper;
import com.easyiot.mapper.IotGatewayMapper;
import com.easyiot.telemetry.TelemetryStorage;
import com.easyiot.modbus.ModbusTcpServer;
import com.easyiot.modbus.ModbusCommandService;
import com.easyiot.modbus.ModbusPointMapping;
import com.easyiot.mqtt.CommandService;
import com.easyiot.mqtt.EmbeddedMqttBroker;
import com.easyiot.runtime.ModbusGatewayTask;
import com.easyiot.runtime.MqttGatewayTask;
import com.easyiot.state.StateStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 设备服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceService {

    private final DeviceMapper deviceMapper;
    private final ProductService productService;
    private final TelemetryStorage telemetryStorage;
    private final StateStore stateStore;
    private final CommandService commandService;
    private final ModbusCommandService modbusCommandService;
    private final ChannelService channelService;
    private final IotChannelMapper channelMapper;
    private final IotGatewayMapper gatewayMapper;
    private final ObjectMapper objectMapper;
    private final EmbeddedMqttBroker embeddedMqttBroker;
    private final RealtimePushService pushService;
    private final ModbusTcpServer modbusServer;

    public PageVO<Device> page(long page, long size, Long productId, String keyword, String status) {
        RequestValidation.page(page, size);
        if (StringUtils.hasText(status) && !Set.of("ONLINE", "OFFLINE", "DISABLED").contains(status)) {
            throw new BizException("不支持的设备状态");
        }
        LambdaQueryWrapper<Device> wrapper = new LambdaQueryWrapper<>();
        if (productId != null) {
            wrapper.eq(Device::getProductId, productId);
        }
        if (StringUtils.hasText(status)) {
            wrapper.eq(Device::getStatus, status);
        }
        if (StringUtils.hasText(keyword)) {
            wrapper.and(w -> w.like(Device::getName, keyword).or().like(Device::getSn, keyword));
        }
        wrapper.orderByDesc(Device::getId);
        Page<Device> result = deviceMapper.selectPage(new Page<>(page, size), wrapper);
        Set<Long> productIds = result.getRecords().stream().map(Device::getProductId)
                .filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.toSet());
        Map<Long, Product> products = productService.getByIds(productIds);
        result.getRecords().forEach(device -> device.setProduct(products.get(device.getProductId())));
        PageVO<Device> vo = PageVO.of(result, d -> d);
        fillGatewayNames(vo.getRecords());
        return vo;
    }

    public Device getById(Long id) {
        Device device = deviceMapper.selectById(id);
        if (device == null) {
            throw BizException.notFound("设备");
        }
        fillProduct(device);
        fillGatewayNames(List.of(device));
        return device;
    }

    public Device create(Device device) {
        device.setName(RequestValidation.requiredText(device.getName(), "设备名称", 128));
        device.setSn(validateSn(device.getSn()));
        device.setDescription(RequestValidation.optionalText(device.getDescription(), "设备描述", 512));
        validateProductId(device.getProductId());
        validateStatus(device.getStatus());
        checkSnUnique(device.getSn(), null);
        device.setId(null);
        if (device.getStatus() == null) {
            device.setStatus("OFFLINE");
        }
        if (device.getEnabled() == null) {
            device.setEnabled(!"DISABLED".equals(device.getStatus()));
        }
        if (Boolean.FALSE.equals(device.getEnabled())) device.setStatus("DISABLED");
        else if ("DISABLED".equals(device.getStatus())) device.setStatus("OFFLINE");
        if (device.getModbusPort() == null) {
            device.setModbusPort(502);
        }
        if (device.getUnitId() == null) {
            device.setUnitId(1);
        }
        if (device.getPollIntervalMs() == null) {
            device.setPollIntervalMs(3000);
        }
        device.setCreatedAt(System.currentTimeMillis());
        deviceMapper.insert(device);
        return getById(device.getId());
    }

    @Transactional
    public Device update(Long id, Device body) {
        Device exists = deviceMapper.selectById(id);
        if (exists == null) {
            throw BizException.notFound("设备");
        }
        String name = body.getName() == null ? exists.getName() : RequestValidation.requiredText(body.getName(), "设备名称", 128);
        String sn = body.getSn() == null ? exists.getSn() : validateSn(body.getSn());
        String description = body.getDescription() == null ? exists.getDescription() : RequestValidation.optionalText(body.getDescription(), "设备描述", 512);
        if (body.getProductId() != null) validateProductId(body.getProductId());
        validateStatus(body.getStatus());
        if (body.getSn() != null) checkSnUnique(sn, id);
        String previousStatus = exists.getStatus();
        if (body.getName() != null) {
            exists.setName(name);
        }
        if (body.getSn() != null) {
            exists.setSn(sn);
        }
        if (body.getProductId() != null) {
            exists.setProductId(body.getProductId());
        }
        if (body.getStatus() != null) {
            exists.setStatus(body.getStatus());
        }
        if (body.getEnabled() != null) {
            exists.setEnabled(body.getEnabled());
        }
        if ("DISABLED".equals(body.getStatus()) && body.getEnabled() == null) exists.setEnabled(false);
        if (Boolean.FALSE.equals(exists.getEnabled())) exists.setStatus("DISABLED");
        else if ("DISABLED".equals(exists.getStatus())) exists.setStatus("OFFLINE");
        if (body.getDescription() != null) {
            exists.setDescription(description);
        }
        if (body.getModbusHost() != null) {
            exists.setModbusHost(body.getModbusHost());
        }
        if (body.getModbusPort() != null) {
            exists.setModbusPort(body.getModbusPort());
        }
        if (body.getUnitId() != null) {
            exists.setUnitId(body.getUnitId());
        }
        if (body.getPollIntervalMs() != null) {
            exists.setPollIntervalMs(body.getPollIntervalMs());
        }
        deviceMapper.updateById(exists);
        if (!java.util.Objects.equals(previousStatus, exists.getStatus())) {
            String updatedStatus = exists.getStatus();
            String updatedSn = exists.getSn();
            afterCommit(() -> {
                if ("DISABLED".equals(updatedStatus)) stateStore.evict(id);
                pushService.pushStatus(id, updatedSn, updatedStatus, System.currentTimeMillis());
            });
        }
        return getById(id);
    }

    @Transactional
    public void delete(Long id) {
        if (deviceMapper.selectForUpdate(id) == null) {
            throw BizException.notFound("设备");
        }
        telemetryStorage.deleteDevice(id);
        deviceMapper.deleteById(id);
        afterCommit(() -> stateStore.evict(id));
    }

    /**
     * 设备最新实时值
     */
    public Map<String, Object> realtime(Long id) {
        Device device = getById(id);
        Map<String, Object> result = new HashMap<>();
        result.put("deviceId", device.getId());
        result.put("sn", device.getSn());
        result.put("status", device.getStatus());
        result.put("values", stateStore.getValues(id));
        result.put("lastOnlineTime", device.getLastOnlineTime());
        return result;
    }

    /**
     * 遥测历史(按 ts 升序)
     */
    public List<Telemetry> telemetry(Long id, String propertyKey, Long start, Long end) {
        getById(id);
        long now = System.currentTimeMillis();
        long s = start != null ? start : now - 24 * 3600_000L;
        long e = end != null ? end : now;
        if (s < 0 || e < 0 || s > e) throw new BizException("遥测时间范围无效：开始时间不能晚于结束时间");
        return telemetryStorage.query(id, propertyKey, s, e);
    }

    /**
     * 下发命令(按三层架构路由):
     * 设备按 SN 反查通道 → 网关:
     * - MODBUS_TCP 网关:按通道点位映射写从站寄存器(FC05/FC06/FC16)
     * - MQTT 网关:向该网关 Broker 发布 iot/device/{sn}/command(指向内嵌 Broker 时走平台内置链路)
     * 无网关时兜底:MQTT 产品经内嵌 Broker 下发;MODBUS_TCP 产品必须经网关
     */
    public Map<String, Object> sendCommand(Long id, String command, Map<String, Object> params) {
        command = RequestValidation.requiredText(command, "命令", 128);
        if ("setProperty".equals(command) && (params == null || params.isEmpty())) {
            throw new BizException("设置属性命令必须包含至少一个属性值");
        }
        if (params != null) {
            for (Map.Entry<String, Object> entry : params.entrySet()) {
                RequestValidation.requiredText(entry.getKey(), "命令参数 Key", 64);
                Object value = entry.getValue();
                if ("setProperty".equals(command) && !(value instanceof String || value instanceof Boolean || value instanceof Number)) {
                    throw new BizException("设置属性命令值必须为数字、布尔值或字符串");
                }
                if (value instanceof Number number && !Double.isFinite(number.doubleValue())) {
                    throw new BizException("命令数值必须为有限数值");
                }
            }
        }
        Device device = getById(id);
        if (Boolean.FALSE.equals(device.getEnabled()) || "DISABLED".equals(device.getStatus())) {
            throw new BizException("设备已禁用，无法下发命令");
        }
        IotChannel channel = channelService.findBySn(device.getSn());
        if (channel != null) {
            if (!Boolean.TRUE.equals(channel.getEnabled())) throw new BizException("设备绑定的通道已禁用，无法下发命令");
            IotGateway gateway = gatewayMapper.selectById(channel.getGatewayId());
            if (gateway != null && Boolean.TRUE.equals(gateway.getEnabled())) {
                hydrateGatewayConfig(gateway);
                if (IotGateway.isModbus(gateway.getProtocol())) {
                    List<ModbusPointMapping> mappings = ModbusGatewayTask.parsePoints(objectMapper, channel);
                    if (mappings.isEmpty()) {
                        throw new BizException("通道未配置 Modbus 点位,无法下发命令");
                    }
                    if (IotGateway.SERVER.equals(gateway.getProtocol())) {
                        return modbusCommandService.sendCommand(device.getSn(), modbusServer.requireClient(gateway),
                                ModbusGatewayTask.unitId(gateway), mappings, command, params);
                    }
                    return modbusCommandService.sendCommand(device.getSn(),
                            ModbusGatewayTask.host(gateway), ModbusGatewayTask.port(gateway),
                            ModbusGatewayTask.unitId(gateway), mappings, command, params, ModbusGatewayTask.timeoutMs(gateway));
                }
                if ("MQTT".equalsIgnoreCase(gateway.getProtocol())) {
                    MqttGatewayTask task = new MqttGatewayTask(gateway, objectMapper, null, null);
                    if (task.targetsEmbeddedBroker(embeddedMqttBroker.getPort())) {
                        // 网关指向本平台内嵌 Broker:复用平台内置下发链路
                        return Map.of("messageId", commandService.sendCommand(device.getSn(), command, params));
                    }
                    try {
                        return Map.of("messageId", task.publishCommand(device.getSn(), command, params));
                    } catch (Exception e) {
                        throw new IllegalStateException("网关 MQTT 命令下发失败: " + e.getMessage(), e);
                    }
                }
            }
            throw new BizException("设备绑定的网关已禁用或协议无效，无法下发命令");
        }
        Product product = productService.requireBySn(device.getProductId());
        if (IotGateway.isModbus(product.getProtocol())) {
            throw new BizException("设备未绑定 MODBUS_TCP 网关通道,无法下发 Modbus 命令");
        }
        return Map.of("messageId", commandService.sendCommand(device.getSn(), command, params));
    }

    public Device findBySn(String sn) {
        return deviceMapper.selectOne(new LambdaQueryWrapper<Device>().eq(Device::getSn, sn));
    }

    private void hydrateGatewayConfig(IotGateway gateway) {
        if (gateway.getConfig() != null) {
            return;
        }
        try {
            gateway.setConfig(gateway.getConfigJson() != null && !gateway.getConfigJson().isBlank()
                    ? objectMapper.readTree(gateway.getConfigJson())
                    : objectMapper.createObjectNode());
        } catch (Exception e) {
            throw new BizException("网关配置解析失败: " + e.getMessage());
        }
    }

    /**
     * 批量填充所属网关名(按通道 deviceSn 反查,轻量实现)
     */
    private void fillGatewayNames(List<Device> devices) {
        if (devices == null || devices.isEmpty()) {
            return;
        }
        List<String> sns = devices.stream().map(Device::getSn).filter(StringUtils::hasText).distinct().toList();
        if (sns.isEmpty()) {
            return;
        }
        List<IotChannel> channels = channelMapper.selectList(new LambdaQueryWrapper<IotChannel>()
                .in(IotChannel::getDeviceSn, sns)
                .orderByAsc(IotChannel::getId));
        Map<String, Long> snToGateway = new HashMap<>();
        for (IotChannel channel : channels) {
            snToGateway.putIfAbsent(channel.getDeviceSn(), channel.getGatewayId());
        }
        Set<Long> gatewayIds = new HashSet<>(snToGateway.values());
        Map<Long, String> gatewayNames = new HashMap<>();
        if (!gatewayIds.isEmpty()) {
            for (IotGateway gateway : gatewayMapper.selectBatchIds(gatewayIds)) {
                gatewayNames.put(gateway.getId(), gateway.getName());
            }
        }
        for (Device device : devices) {
            Long gatewayId = snToGateway.get(device.getSn());
            device.setGatewayName(gatewayId != null ? gatewayNames.get(gatewayId) : null);
        }
    }

    private void checkSnUnique(String sn, Long excludeId) {
        if (!StringUtils.hasText(sn)) {
            return;
        }
        Device found = findBySn(sn);
        if (found != null && !found.getId().equals(excludeId)) {
            throw new BizException("设备 SN 已存在: " + sn);
        }
    }

    private String validateSn(String value) {
        String sn = RequestValidation.requiredText(value, "设备 SN", 64);
        if (sn.contains("/") || sn.contains("+") || sn.contains("#") || sn.indexOf('\0') >= 0) {
            throw new BizException("设备 SN 不能包含 /、+、# 或空字符，以保证 MQTT 主题可正确路由");
        }
        return sn;
    }

    private void validateProductId(Long productId) {
        if (productId == null || productId < 1) throw new BizException("请选择有效的所属产品");
        productService.requireBySn(productId);
    }

    private void validateStatus(String status) {
        if (status != null && !Set.of("ONLINE", "OFFLINE", "DISABLED").contains(status)) {
            throw new BizException("不支持的设备状态");
        }
    }

    private void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { action.run(); }
        });
    }

    private void fillProduct(Device device) {
        try {
            Product product = productService.getById(device.getProductId());
            device.setProduct(product);
        } catch (BizException e) {
            log.warn("product {} not found for device {}", device.getProductId(), device.getId());
        }
    }
}
