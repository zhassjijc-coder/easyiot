package com.easyiot.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.easyiot.auth.LoginUser;
import com.easyiot.auth.UserContext;
import com.easyiot.common.BizException;
import com.easyiot.entity.CloudScene;
import com.easyiot.mapper.CloudSceneMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 场景文档在写入前校验，避免损坏画布及未经授权的覆盖。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CloudSceneService {
    private static final Set<String> COMPONENT_TYPES = Set.of(
            "metric", "gauge", "ring", "thermometer", "level", "line", "bar", "area",
            "status", "indicator", "alarmList", "dataTable", "clock", "text", "image",
            "rectangle", "pipe", "pump", "valve", "fan", "motor", "conveyor", "switch", "button");
    private final CloudSceneMapper cloudSceneMapper;
    private final ObjectMapper objectMapper;

    public List<CloudScene> listVisible() {
        return listVisible(false);
    }

    public List<CloudScene> listVisible(boolean summaryOnly) {
        LoginUser user = currentUser();
        LambdaQueryWrapper<CloudScene> wrapper = new LambdaQueryWrapper<CloudScene>()
                .orderByDesc(CloudScene::getUpdatedAt).orderByDesc(CloudScene::getId);
        if (!user.isAdmin()) {
            wrapper.eq(CloudScene::getOwnerUserId, user.getId());
        }
        if (summaryOnly) {
            wrapper.select(CloudScene::getId, CloudScene::getName, CloudScene::getDescription, CloudScene::getUpdatedAt);
            return cloudSceneMapper.selectList(wrapper);
        }
        List<CloudScene> scenes = cloudSceneMapper.selectList(wrapper);
        scenes.forEach(this::fillDocument);
        return scenes;
    }

    public CloudScene getById(Long id) {
        CloudScene scene = getVisible(id);
        fillDocument(scene);
        return scene;
    }

    public CloudScene create(CloudScene body) {
        LoginUser user = currentUser();
        CloudScene scene = new CloudScene();
        scene.setName(validateName(body.getName()));
        scene.setDescription(validateDescription(body.getDescription()));
        scene.setDocumentJson(toJson(body.getDocument() == null ? defaultDocument() : body.getDocument()));
        scene.setOwnerUserId(user.getId());
        long now = System.currentTimeMillis();
        scene.setCreatedAt(now);
        scene.setUpdatedAt(now);
        cloudSceneMapper.insert(scene);
        fillDocument(scene);
        return scene;
    }

    public CloudScene update(Long id, CloudScene body) {
        CloudScene scene = getVisible(id);
        // Complete validation before touching the existing entity or database.
        String name = body.getName() == null ? scene.getName() : validateName(body.getName());
        String description = body.getDescription() == null ? scene.getDescription() : validateDescription(body.getDescription());
        String document = body.getDocument() == null ? scene.getDocumentJson() : toJson(body.getDocument());
        scene.setName(name);
        scene.setDescription(description);
        scene.setDocumentJson(document);
        scene.setUpdatedAt(System.currentTimeMillis());
        cloudSceneMapper.updateById(scene);
        fillDocument(scene);
        return scene;
    }

    public void delete(Long id) {
        getVisible(id);
        cloudSceneMapper.deleteById(id);
    }

    private CloudScene getVisible(Long id) {
        LoginUser user = currentUser();
        CloudScene scene = cloudSceneMapper.selectById(id);
        if (scene == null) {
            throw BizException.notFound("云组态场景");
        }
        if (!user.isAdmin() && !user.getId().equals(scene.getOwnerUserId())) {
            throw BizException.forbidden("无权访问该云组态场景");
        }
        return scene;
    }

    private LoginUser currentUser() {
        LoginUser user = UserContext.get();
        if (user == null) {
            throw new BizException(401, "未登录");
        }
        return user;
    }

    private String validateName(String name) {
        if (name == null || name.isBlank() || name.strip().length() > 128) {
            throw new BizException("场景名称不能为空且不能超过 128 个字符");
        }
        return name.strip();
    }

    private String validateDescription(String description) {
        if (description != null && description.length() > 512) {
            throw new BizException("场景描述不能超过 512 个字符");
        }
        return description;
    }

    private ObjectNode defaultDocument() {
        ObjectNode document = objectMapper.createObjectNode();
        document.put("version", 1).put("width", 1440).put("height", 900)
                .put("background", "#ffffff").put("showGrid", true);
        document.putArray("components");
        return document;
    }

    private void fillDocument(CloudScene scene) {
        String documentJson = scene.getDocumentJson();
        if (documentJson != null && !documentJson.isBlank()) {
            try {
                scene.setDocument(objectMapper.readTree(documentJson));
                return;
            } catch (JsonProcessingException e) {
                log.warn("Failed to parse cloud scene document: scene {}", scene.getId());
            }
        }
        scene.setDocument(defaultDocument());
    }

    private String toJson(JsonNode document) {
        validateDocument(document);
        try {
            String json = objectMapper.writeValueAsString(document);
            if (json.length() > 1_048_576) {
                throw new BizException("场景文档不能超过 1 MB");
            }
            return json;
        } catch (JsonProcessingException e) {
            throw new BizException("场景文档 JSON 序列化失败");
        }
    }

    private void validateDocument(JsonNode document) {
        if (document == null || !document.isObject() || !document.path("version").isIntegralNumber()
                || document.path("version").asLong() != 1) {
            throw new BizException("场景文档必须为 version 为 1 的 JSON 对象");
        }
        double canvasWidth = number(document, "width", 320, 4096);
        double canvasHeight = number(document, "height", 320, 4096);
        if (canvasWidth != Math.rint(canvasWidth) || canvasHeight != Math.rint(canvasHeight)) {
            throw new BizException("画布宽度和高度必须为整数");
        }
        if (!requiredText(document, "background", 128).matches("(?i)#[0-9a-f]{6}")) {
            throw new BizException("画布背景必须为六位十六进制颜色");
        }
        if (!document.path("showGrid").isBoolean()) {
            throw new BizException("showGrid 必须为布尔值");
        }
        if (document.has("showDemoData") && !document.path("showDemoData").isBoolean()) {
            throw new BizException("showDemoData 必须为布尔值");
        }
        JsonNode components = document.path("components");
        if (!components.isArray() || components.size() > 200) {
            throw new BizException("components 必须为数组且最多包含 200 个组件");
        }
        Set<String> ids = new HashSet<>();
        for (JsonNode component : components) {
            if (!component.isObject()) {
                throw new BizException("每个组件必须为 JSON 对象");
            }
            String id = requiredText(component, "id", 128);
            if (!ids.add(id)) {
                throw new BizException("组件 id 不能重复");
            }
            if (!COMPONENT_TYPES.contains(requiredText(component, "type", 64))) {
                throw new BizException("不支持的组件类型");
            }
            double x = number(component, "x", 0, canvasWidth);
            double y = number(component, "y", 0, canvasHeight);
            double width = number(component, "width", 32, canvasWidth);
            double height = number(component, "height", 24, canvasHeight);
            if (x + width > canvasWidth + 0.000001 || y + height > canvasHeight + 0.000001) {
                throw new BizException("组件不能超出画布范围");
            }
            if (!component.path("title").isTextual() || component.path("title").asText().length() > 128) {
                throw new BizException("组件 title 必须为字符串且不能超过 128 个字符");
            }
            optionalText(component, "propertyKey", 128);
            optionalText(component, "color", 128);
            optionalText(component, "unit", 32);
            optionalText(component, "text", 4096);
            optionalText(component, "imageUrl", 8192);
            optionalText(component, "command", 128);
            if (component.hasNonNull("deviceId") && (!component.path("deviceId").isIntegralNumber()
                    || !component.path("deviceId").canConvertToLong() || component.path("deviceId").asLong() < 1)) {
                throw new BizException("deviceId 必须为正整数");
            }
            for (String field : List.of("min", "max", "demoValue", "rotation")) {
                if (component.hasNonNull(field)) {
                    number(component, field, -1.0e12, 1.0e12);
                }
            }
            if (component.hasNonNull("min") && component.hasNonNull("max")
                    && component.path("min").asDouble() >= component.path("max").asDouble()) {
                throw new BizException("组件 min 必须小于 max");
            }
            if (component.hasNonNull("precision") && (!component.path("precision").isIntegralNumber()
                    || component.path("precision").asLong() < 0 || component.path("precision").asLong() > 8)) {
                throw new BizException("precision 必须为 0 到 8 的整数");
            }
        }
    }

    private double number(JsonNode node, String field, double min, double max) {
        JsonNode value = node.path(field);
        double number = value.asDouble(Double.NaN);
        if (!value.isNumber() || !Double.isFinite(number) || number < min || number > max) {
            throw new BizException(field + " 必须为 " + min + " 到 " + max + " 范围内的有限数值");
        }
        return number;
    }

    private String requiredText(JsonNode node, String field, int maxLength) {
        JsonNode value = node.path(field);
        if (!value.isTextual() || value.asText().isBlank() || value.asText().length() > maxLength) {
            throw new BizException(field + " 必须为非空字符串且不能超过 " + maxLength + " 个字符");
        }
        return value.asText();
    }

    private void optionalText(JsonNode node, String field, int maxLength) {
        if (node.hasNonNull(field) && (!node.path(field).isTextual() || node.path(field).asText().length() > maxLength)) {
            throw new BizException(field + " 必须为字符串且不能超过 " + maxLength + " 个字符");
        }
    }
}
