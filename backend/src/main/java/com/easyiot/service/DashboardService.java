package com.easyiot.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.easyiot.auth.LoginUser;
import com.easyiot.auth.UserContext;
import com.easyiot.common.BizException;
import com.easyiot.common.RequestValidation;
import com.easyiot.entity.Dashboard;
import com.easyiot.mapper.DashboardMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;
import java.util.HashSet;

/**
 * 看板服务: admin 可见全部,user 仅可见自己的
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DashboardService {

    private final DashboardMapper dashboardMapper;
    private final ObjectMapper objectMapper;

    public List<Dashboard> listVisible() {
        return listVisible(false);
    }

    public List<Dashboard> listVisible(boolean summaryOnly) {
        LoginUser user = currentUser();
        LambdaQueryWrapper<Dashboard> wrapper = new LambdaQueryWrapper<Dashboard>().orderByDesc(Dashboard::getId);
        if (!user.isAdmin()) {
            wrapper.eq(Dashboard::getOwnerUserId, user.getId());
        }
        if (summaryOnly) {
            wrapper.select(Dashboard::getId, Dashboard::getName, Dashboard::getDescription, Dashboard::getUpdatedAt);
            return dashboardMapper.selectList(wrapper);
        }
        List<Dashboard> list = dashboardMapper.selectList(wrapper);
        list.forEach(this::fillWidgets);
        return list;
    }

    public Dashboard getById(Long id) {
        Dashboard dashboard = dashboardMapper.selectById(id);
        if (dashboard == null) {
            throw BizException.notFound("看板");
        }
        checkVisible(dashboard);
        fillWidgets(dashboard);
        return dashboard;
    }

    public Dashboard create(Dashboard body) {
        LoginUser user = currentUser();
        Dashboard dashboard = new Dashboard();
        dashboard.setName(RequestValidation.requiredText(body.getName(), "看板名称", 128));
        dashboard.setDescription(RequestValidation.optionalText(body.getDescription(), "看板描述", 512));
        dashboard.setWidgetsJson(toJson(body.getWidgets()));
        dashboard.setOwnerUserId(user.getId());
        long now = System.currentTimeMillis();
        dashboard.setCreatedAt(now);
        dashboard.setUpdatedAt(now);
        dashboardMapper.insert(dashboard);
        return getById(dashboard.getId());
    }

    public Dashboard update(Long id, Dashboard body) {
        Dashboard exists = dashboardMapper.selectById(id);
        if (exists == null) {
            throw BizException.notFound("看板");
        }
        checkVisible(exists);
        String name = body.getName() == null ? exists.getName() : RequestValidation.requiredText(body.getName(), "看板名称", 128);
        String description = body.getDescription() == null ? exists.getDescription() : RequestValidation.optionalText(body.getDescription(), "看板描述", 512);
        String widgets = body.getWidgets() == null ? exists.getWidgetsJson() : toJson(body.getWidgets());
        if (body.getName() != null) {
            exists.setName(name);
        }
        if (body.getDescription() != null) {
            exists.setDescription(description);
        }
        if (body.getWidgets() != null) {
            exists.setWidgetsJson(widgets);
        }
        exists.setUpdatedAt(System.currentTimeMillis());
        dashboardMapper.updateById(exists);
        return getById(id);
    }

    public void delete(Long id) {
        Dashboard exists = dashboardMapper.selectById(id);
        if (exists == null) {
            throw BizException.notFound("看板");
        }
        checkVisible(exists);
        dashboardMapper.deleteById(id);
    }

    private void checkVisible(Dashboard dashboard) {
        LoginUser user = currentUser();
        if (!user.isAdmin() && !user.getId().equals(dashboard.getOwnerUserId())) {
            throw BizException.forbidden("无权访问该看板");
        }
    }

    private LoginUser currentUser() {
        LoginUser user = UserContext.get();
        if (user == null) {
            throw new BizException(401, "未登录");
        }
        return user;
    }

    private void fillWidgets(Dashboard dashboard) {
        String json = dashboard.getWidgetsJson();
        if (json != null && !json.isBlank()) {
            try {
                dashboard.setWidgets(objectMapper.readTree(json));
                return;
            } catch (JsonProcessingException e) {
                log.warn("parse dashboard widgets failed: {}", e.getMessage());
            }
        }
        dashboard.setWidgets(objectMapper.createArrayNode());
    }

    private String toJson(JsonNode widgets) {
        if (widgets != null) validateWidgets(widgets);
        try {
            return widgets == null ? "[]" : objectMapper.writeValueAsString(widgets);
        } catch (JsonProcessingException e) {
            throw new BizException("widgets JSON 序列化失败");
        }
    }

    private void validateWidgets(JsonNode widgets) {
        if (!widgets.isArray() || widgets.size() > 200) throw new BizException("看板 widgets 必须为数组且最多包含 200 项");
        Set<String> ids = new HashSet<>();
        Set<String> types = Set.of("valueCard", "lineChart", "gauge", "deviceStatus", "alarmList");
        for (JsonNode widget : widgets) {
            if (!widget.isObject() || !widget.path("i").isTextual()) throw new BizException("看板组件必须为包含字符串 i 的对象");
            String id = RequestValidation.requiredText(widget.path("i").asText(), "组件 i", 128);
            if (!ids.add(id)) throw new BizException("看板组件 i 不能重复");
            if (!types.contains(widget.path("type").asText())) throw new BizException("不支持的看板组件类型");
            if (!widget.path("title").isTextual() || widget.path("title").asText().length() > 128) throw new BizException("组件标题必须为不超过 128 个字符的字符串");
            for (String field : Set.of("x", "y", "w", "h")) {
                JsonNode value = widget.path(field);
                if (!value.isNumber() || !Double.isFinite(value.asDouble()) || value.asDouble() != Math.rint(value.asDouble())
                        || value.asDouble() < (field.equals("w") || field.equals("h") ? 1 : 0)) {
                    throw new BizException("看板组件布局 x/y/w/h 必须为有效整数，宽度和高度必须大于 0");
                }
            }
            if (widget.hasNonNull("deviceId") && (!widget.path("deviceId").isIntegralNumber() || widget.path("deviceId").asLong() < 1)) {
                throw new BizException("看板绑定设备 ID 必须为正整数");
            }
            if (widget.hasNonNull("propertyKey") && (!widget.path("propertyKey").isTextual() || widget.path("propertyKey").asText().length() > 64)) {
                throw new BizException("看板属性 Key 必须为不超过 64 个字符的字符串");
            }
        }
    }
}
