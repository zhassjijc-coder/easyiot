package com.easyiot.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.easyiot.common.BizException;
import com.easyiot.common.PageVO;
import com.easyiot.common.RequestValidation;
import com.easyiot.entity.IotChannel;
import com.easyiot.entity.IotGateway;
import com.easyiot.mapper.IotChannelMapper;
import com.easyiot.mapper.IotGatewayMapper;
import com.easyiot.runtime.GatewayRuntimeManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Locale;

/**
 * 网关服务:CRUD + 启停(运行时由 {@link GatewayRuntimeManager} 管理)
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GatewayService {

    private static final Set<String> PROTOCOLS = Set.of("MODBUS_TCP", IotGateway.SERVER, "MQTT");

    private final IotGatewayMapper gatewayMapper;
    private final IotChannelMapper channelMapper;
    private final GatewayRuntimeManager runtimeManager;

    public PageVO<IotGateway> page(long page, long size, String keyword) {
        RequestValidation.page(page, size);
        LambdaQueryWrapper<IotGateway> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(keyword)) {
            wrapper.like(IotGateway::getName, keyword);
        }
        wrapper.orderByAsc(IotGateway::getId);
        Page<IotGateway> result = gatewayMapper.selectPage(new Page<>(page, size), wrapper);
        return PageVO.of(result, this::hydrate);
    }

    public List<IotGateway> listAll() {
        List<IotGateway> gateways = gatewayMapper.selectList(new LambdaQueryWrapper<IotGateway>()
                .orderByAsc(IotGateway::getId));
        gateways.forEach(this::hydrate);
        return gateways;
    }

    public IotGateway getById(Long id) {
        IotGateway gateway = require(id);
        return hydrate(gateway);
    }

    public synchronized IotGateway create(IotGateway gateway) {
        validate(gateway);
        gateway.setId(null);
        gateway.setStatus("STOPPED");
        gateway.setLastError(null);
        if (gateway.getEnabled() == null) {
            gateway.setEnabled(true);
        }
        long now = System.currentTimeMillis();
        gateway.setCreatedAt(now);
        gateway.setUpdatedAt(now);
        gateway.setConfigJson(gateway.getConfig() != null ? gateway.getConfig().toString() : "{}");
        gatewayMapper.insert(gateway);
        // enabled 的网关创建后自动拉起(与启动时自动 start 行为一致)
        if (Boolean.TRUE.equals(gateway.getEnabled())) {
            try {
                runtimeManager.start(gateway.getId());
            } catch (Exception e) {
                log.warn("auto start new gateway {} failed: {}", gateway.getId(), e.getMessage());
            }
        }
        return getById(gateway.getId());
    }

    public synchronized IotGateway update(Long id, IotGateway body) {
        IotGateway exists = require(id);
        runtimeManager.hydrateConfig(exists);
        if (body.getName() != null) {
            exists.setName(body.getName());
        }
        if (body.getProtocol() != null && !body.getProtocol().equalsIgnoreCase(exists.getProtocol())) {
            throw new BizException("已创建的网关不能更换协议，请新建网关");
        }
        if (body.getConfig() != null) {
            exists.setConfig(body.getConfig());
        }
        boolean enabling = Boolean.FALSE.equals(exists.getEnabled()) && Boolean.TRUE.equals(body.getEnabled());
        if (body.getEnabled() != null) {
            exists.setEnabled(body.getEnabled());
        }
        validate(exists);
        exists.setConfigJson(exists.getConfig().toString());
        exists.setUpdatedAt(System.currentTimeMillis());
        gatewayMapper.updateById(exists);
        // 运行中则重启生效;被禁用则停止
        try {
            if (enabling) runtimeManager.start(id);
            else runtimeManager.restartIfRunning(id);
        } catch (Exception e) {
            log.warn("restart gateway {} after update failed: {}", id, e.getMessage());
        }
        return getById(id);
    }

    @Transactional
    public void delete(Long id) {
        if (gatewayMapper.selectById(id) == null) {
            throw BizException.notFound("网关");
        }
        runtimeManager.stop(id);
        channelMapper.delete(new LambdaQueryWrapper<IotChannel>().eq(IotChannel::getGatewayId, id));
        gatewayMapper.deleteById(id);
    }

    /**
     * 启动网关
     */
    public IotGateway start(Long id) {
        IotGateway gateway = require(id);
        if (Boolean.FALSE.equals(gateway.getEnabled())) throw new BizException("请先启用网关再启动");
        runtimeManager.start(id);
        return getById(id);
    }

    /**
     * 停止网关
     */
    public IotGateway stop(Long id) {
        require(id);
        runtimeManager.stop(id);
        return getById(id);
    }

    /**
     * 运行状态(最近采集时间 / 成功失败计数 / 各通道最新值)
     */
    public Map<String, Object> runtimeInfo(Long id) {
        require(id);
        return runtimeManager.runtimeInfo(id);
    }

    private void validate(IotGateway gateway) {
        if (!StringUtils.hasText(gateway.getName())) {
            throw new BizException("网关名称不能为空");
        }
        if (gateway.getName().length() > 128) throw new BizException("网关名称最多 128 个字符");
        if (gateway.getProtocol() == null || !PROTOCOLS.contains(gateway.getProtocol().toUpperCase(Locale.ROOT))) {
            throw new BizException("网关协议必须是 MODBUS_TCP、MODBUS_TCP_SERVER 或 MQTT");
        }
        gateway.setProtocol(gateway.getProtocol().toUpperCase(Locale.ROOT));
        if (gateway.getConfig() == null || !gateway.getConfig().isObject()) {
            throw new BizException("网关配置 config 不能为空");
        }
        if ("MODBUS_TCP".equals(gateway.getProtocol())
                && (!gateway.getConfig().hasNonNull("host") || !gateway.getConfig().get("host").isTextual()
                || gateway.getConfig().get("host").asText().isBlank())) {
            throw new BizException("MODBUS_TCP 网关必须配置 host");
        }
        if ("MQTT".equals(gateway.getProtocol())
                && (!gateway.getConfig().hasNonNull("brokerHost") || !gateway.getConfig().get("brokerHost").isTextual()
                || gateway.getConfig().get("brokerHost").asText().isBlank())) {
            throw new BizException("MQTT 网关必须配置 brokerHost");
        }
        if (IotGateway.isModbus(gateway.getProtocol())) {
            if (IotGateway.SERVER.equals(gateway.getProtocol())) {
                validateReverse(gateway);
            } else {
                if (!gateway.getConfig().hasNonNull("port")) throw new BizException("请填写 Modbus TCP 端口");
                validateInteger(gateway, "port", 1, 65535);
            }
            validateInteger(gateway, "unitId", 1, 255);
            validateInteger(gateway, "pollIntervalMs", IotGateway.SERVER.equals(gateway.getProtocol()) ? 500 : 1, Integer.MAX_VALUE);
            validateInteger(gateway, "timeoutMs", 1, 60000);
        } else {
            validateInteger(gateway, "brokerPort", 1, 65535);
            validateInteger(gateway, "qos", 0, 2);
            var topics = gateway.getConfig().get("subscribeTopics");
            if (topics != null && !topics.isNull()) {
                if (!topics.isArray()) throw new BizException("MQTT subscribeTopics 必须是数组");
                for (var topic : topics) {
                    if (!topic.isTextual() || topic.asText().isBlank()) {
                        throw new BizException("MQTT 订阅主题必须是非空字符串");
                    }
                }
            }
        }
    }

    private void validateReverse(IotGateway gateway) {
        var config = gateway.getConfig();
        String heartbeat = config.path("heartbeat").textValue();
        if (heartbeat == null || heartbeat.isBlank() || heartbeat.length() > 512) throw new BizException("请填写有效的设备心跳内容");
        String code;
        switch (config.path("heartbeatFormat").asText("TEXT")) {
            case "TEXT" -> code = HexFormat.of().formatHex(heartbeat.getBytes(StandardCharsets.UTF_8));
            case "HEX" -> code = heartbeat.replace(" ", "").toLowerCase(Locale.ROOT);
            default -> throw new BizException("心跳格式必须是 TEXT 或 HEX");
        }
        if (!code.matches("(?:[0-9a-f]{2}){2,128}")) {
            throw new BizException("心跳必须为 2–128 字节，HEX 请使用完整的十六进制字节");
        }
        var query = new LambdaQueryWrapper<IotGateway>().select(IotGateway::getReverseCode)
                .isNotNull(IotGateway::getReverseCode).ne(gateway.getId() != null, IotGateway::getId, gateway.getId());
        for (var existing : gatewayMapper.selectList(query)) {
            String other = existing.getReverseCode();
            if (code.startsWith(other) || other.startsWith(code)) {
                throw new BizException("心跳重复或互为前缀，请为每台设备设置唯一的完整心跳");
            }
        }
        gateway.setReverseCode(code);
        validateInteger(gateway, "heartbeatTimeoutSec", 5, 3600);
    }

    private void validateInteger(IotGateway gateway, String key, int min, int max) {
        var value = gateway.getConfig().get(key);
        if (value != null && !value.isNull()
                && (!value.isIntegralNumber() || !value.canConvertToInt()
                || value.asInt() < min || value.asInt() > max)) {
            throw new BizException("网关配置 " + key + " 必须是 " + min + " 到 " + max + " 之间的整数");
        }
    }

    private IotGateway require(Long id) {
        IotGateway gateway = gatewayMapper.selectById(id);
        if (gateway == null) {
            throw BizException.notFound("网关");
        }
        return gateway;
    }

    private IotGateway hydrate(IotGateway gateway) {
        runtimeManager.hydrateConfig(gateway);
        runtimeManager.describeConnection(gateway);
        return gateway;
    }
}
