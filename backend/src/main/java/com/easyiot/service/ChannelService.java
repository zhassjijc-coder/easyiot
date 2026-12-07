package com.easyiot.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.easyiot.common.BizException;
import com.easyiot.entity.IotChannel;
import com.easyiot.entity.IotGateway;
import com.easyiot.mapper.IotChannelMapper;
import com.easyiot.mapper.IotGatewayMapper;
import com.easyiot.runtime.GatewayRuntimeManager;
import com.easyiot.modbus.ModbusPointValidation;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 通道服务:挂在网关下,绑定设备 SN + 自定义点位(points 随通道整体保存)
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChannelService {

    private final IotChannelMapper channelMapper;
    private final IotGatewayMapper gatewayMapper;
    private final GatewayRuntimeManager runtimeManager;

    /**
     * 网关下通道列表
     */
    public List<IotChannel> listByGateway(Long gatewayId) {
        requireGateway(gatewayId);
        List<IotChannel> channels = channelMapper.selectList(new LambdaQueryWrapper<IotChannel>()
                .eq(IotChannel::getGatewayId, gatewayId)
                .orderByAsc(IotChannel::getId));
        channels.forEach(runtimeManager::hydratePoints);
        return channels;
    }

    public IotChannel getById(Long id) {
        IotChannel channel = require(id);
        runtimeManager.hydratePoints(channel);
        return channel;
    }

    public IotChannel create(Long gatewayId, IotChannel channel) {
        IotGateway gateway = requireGateway(gatewayId);
        validate(channel, gateway);
        channel.setId(null);
        channel.setGatewayId(gatewayId);
        if (channel.getEnabled() == null) {
            channel.setEnabled(true);
        }
        long now = System.currentTimeMillis();
        channel.setCreatedAt(now);
        channel.setUpdatedAt(now);
        channel.setPointsJson(channel.getPoints() != null ? channel.getPoints().toString() : "[]");
        channelMapper.insert(channel);
        runtimeManager.restartIfRunning(gatewayId);
        return getById(channel.getId());
    }

    public IotChannel update(Long id, IotChannel body) {
        IotChannel exists = require(id);
        runtimeManager.hydratePoints(exists);
        if (body.getName() != null) {
            exists.setName(body.getName());
        }
        if (body.getDeviceSn() != null) {
            exists.setDeviceSn(body.getDeviceSn());
        }
        if (body.getPoints() != null) {
            exists.setPoints(body.getPoints());
            exists.setPointsJson(body.getPoints().toString());
        }
        if (body.getEnabled() != null) {
            exists.setEnabled(body.getEnabled());
        }
        validate(exists, requireGateway(exists.getGatewayId()));
        exists.setUpdatedAt(System.currentTimeMillis());
        channelMapper.updateById(exists);
        runtimeManager.restartIfRunning(exists.getGatewayId());
        return getById(id);
    }

    public void delete(Long id) {
        IotChannel exists = require(id);
        channelMapper.deleteById(id);
        runtimeManager.restartIfRunning(exists.getGatewayId());
    }

    /**
     * 命令路由仅允许唯一的启用通道/网关；禁用绑定不能回退到其他 Broker。
     */
    public IotChannel findBySn(String sn) {
        if (sn == null || sn.isBlank()) {
            return null;
        }
        List<IotChannel> bindings = channelMapper.selectList(new LambdaQueryWrapper<IotChannel>()
                .eq(IotChannel::getDeviceSn, sn)
                .orderByAsc(IotChannel::getId));
        if (bindings.isEmpty()) return null;
        IotChannel selected = null;
        for (IotChannel channel : bindings) {
            if (!Boolean.TRUE.equals(channel.getEnabled())) continue;
            IotGateway gateway = gatewayMapper.selectById(channel.getGatewayId());
            if (gateway == null || !Boolean.TRUE.equals(gateway.getEnabled())) continue;
            if (selected != null) {
                throw new BizException("设备存在多个启用的网关通道绑定，请先明确唯一命令路由");
            }
            selected = channel;
        }
        if (selected == null) throw new BizException("设备绑定的通道或网关已禁用，无法下发命令");
        return selected;
    }

    private void validate(IotChannel channel, IotGateway gateway) {
        if (!StringUtils.hasText(channel.getName())) {
            throw new BizException("通道名称不能为空");
        }
        if (!StringUtils.hasText(channel.getDeviceSn())) {
            throw new BizException("通道必须绑定设备 SN");
        }
        if (channel.getName().length() > 128 || channel.getDeviceSn().length() > 64) {
            throw new BizException("通道名称或设备 SN 超出允许长度");
        }
        JsonNode points = channel.getPoints();
        if (points == null) return; // empty MQTT mappings intentionally enable payload.data passthrough
        if (!points.isArray()) throw new BizException("通道 points 必须是数组");
        Set<String> keys = new HashSet<>();
        for (JsonNode point : points) {
            if (!point.isObject()) throw new BizException("通道点位必须是对象");
            JsonNode key = point.get("propertyKey");
            if (key == null || !key.isTextual() || key.textValue().isBlank() || key.textValue().length() > 64) {
                throw new BizException("通道点位 propertyKey 不能为空且最多 64 个字符");
            }
            if (!keys.add(key.textValue())) throw new BizException("通道点位 propertyKey 不能重复");
            if ("MODBUS_TCP".equalsIgnoreCase(gateway.getProtocol())) {
                ModbusPointValidation.validate(point);
            } else if ("MQTT".equalsIgnoreCase(gateway.getProtocol())) {
                JsonNode path = point.get("path"), type = point.get("dataType");
                if (path == null || !path.isTextual() || path.textValue().isBlank()) {
                    throw new BizException("MQTT 通道点位必须配置 path");
                }
                if (type != null && !type.isNull() && (!type.isTextual()
                        || !Set.of("NUMBER", "BOOLEAN", "STRING", "ENUM").contains(type.asText().toUpperCase(Locale.ROOT)))) {
                    throw new BizException("MQTT 通道点位 dataType 不受支持");
                }
            }
        }
    }

    private IotChannel require(Long id) {
        IotChannel channel = channelMapper.selectById(id);
        if (channel == null) {
            throw BizException.notFound("通道");
        }
        return channel;
    }

    private IotGateway requireGateway(Long gatewayId) {
        IotGateway gateway = gatewayMapper.selectById(gatewayId);
        if (gateway == null) {
            throw BizException.notFound("网关");
        }
        return gateway;
    }
}
