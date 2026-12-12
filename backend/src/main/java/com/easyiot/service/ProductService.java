package com.easyiot.service;

import com.easyiot.common.BizException;
import com.easyiot.common.RequestValidation;
import com.easyiot.entity.AlarmRule;
import com.easyiot.entity.Device;
import com.easyiot.entity.Product;
import com.easyiot.mapper.AlarmRuleMapper;
import com.easyiot.mapper.DeviceMapper;
import com.easyiot.modbus.ModbusPointValidation;
import com.easyiot.mapper.ProductMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.easyiot.common.PageVO;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.Locale;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 产品/物模型服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProductService {

    private final ProductMapper productMapper;
    private final ObjectMapper objectMapper;
    private final DeviceMapper deviceMapper;
    private final AlarmRuleMapper alarmRuleMapper;

    public PageVO<Product> page(long page, long size, String keyword) {
        RequestValidation.page(page, size);
        LambdaQueryWrapper<Product> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(keyword)) {
            wrapper.like(Product::getName, keyword).or().like(Product::getCode, keyword);
        }
        wrapper.orderByDesc(Product::getId);
        Page<Product> result = productMapper.selectPage(new Page<>(page, size), wrapper);
        result.getRecords().forEach(this::fillProperties);
        return PageVO.of(result, p -> p);
    }

    public Product getById(Long id) {
        Product product = productMapper.selectById(id);
        if (product == null) {
            throw BizException.notFound("产品");
        }
        fillProperties(product);
        return product;
    }

    public Product create(Product product) {
        product.setName(RequestValidation.requiredText(product.getName(), "产品名称", 128));
        product.setCode(RequestValidation.requiredText(product.getCode(), "产品编码", 64));
        product.setCategory(RequestValidation.optionalText(product.getCategory(), "产品分类", 64));
        product.setDescription(RequestValidation.optionalText(product.getDescription(), "产品描述", 512));
        product.setProtocol(protocol(product.getProtocol() == null ? "MQTT" : product.getProtocol()));
        product.setPropertiesJson(toPropertiesJson(product.getProperties() == null ? objectMapper.createArrayNode() : product.getProperties()));
        checkCodeUnique(product.getCode(), null);
        product.setId(null);
        product.setCreatedAt(System.currentTimeMillis());
        productMapper.insert(product);
        return getById(product.getId());
    }

    public Product update(Long id, Product body) {
        Product exists = productMapper.selectById(id);
        if (exists == null) {
            throw BizException.notFound("产品");
        }
        String name = body.getName() == null ? exists.getName() : RequestValidation.requiredText(body.getName(), "产品名称", 128);
        String code = body.getCode() == null ? exists.getCode() : RequestValidation.requiredText(body.getCode(), "产品编码", 64);
        String category = body.getCategory() == null ? exists.getCategory() : RequestValidation.optionalText(body.getCategory(), "产品分类", 64);
        String description = body.getDescription() == null ? exists.getDescription() : RequestValidation.optionalText(body.getDescription(), "产品描述", 512);
        String protocol = body.getProtocol() == null ? exists.getProtocol() : protocol(body.getProtocol());
        String properties = body.getProperties() == null ? exists.getPropertiesJson() : toPropertiesJson(body.getProperties());
        if (body.getCode() != null) checkCodeUnique(code, id);
        exists.setName(name); exists.setCode(code); exists.setCategory(category); exists.setDescription(description);
        exists.setProtocol(protocol); exists.setPropertiesJson(properties);
        productMapper.updateById(exists);
        return getById(id);
    }

    public void delete(Long id) {
        if (productMapper.selectById(id) == null) {
            throw BizException.notFound("产品");
        }
        if (deviceMapper.selectCount(new LambdaQueryWrapper<Device>().eq(Device::getProductId, id)) > 0) {
            throw new BizException("产品仍有关联设备，请先删除或调整设备所属产品");
        }
        if (alarmRuleMapper.selectCount(new LambdaQueryWrapper<AlarmRule>().eq(AlarmRule::getProductId, id)) > 0) {
            throw new BizException("产品仍有关联告警规则，请先删除或调整规则所属产品");
        }
        productMapper.deleteById(id);
    }

    /**
     * 物模型属性数组整体保存(统一字段名: key -> propertyKey)
     */
    public Product saveProperties(Long id, JsonNode properties) {
        Product exists = productMapper.selectById(id);
        if (exists == null) {
            throw BizException.notFound("产品");
        }
        exists.setPropertiesJson(toPropertiesJson(properties));
        productMapper.updateById(exists);
        return getById(id);
    }

    /**
     * 属性 key 字段统一为 propertyKey(兼容旧数据使用的 key)
     */
    private JsonNode normalizeProperties(JsonNode properties) {
        var normalized = objectMapper.createArrayNode();
        for (JsonNode prop : properties) {
            if (!prop.isObject()) {
                continue;
            }
            var obj = (com.fasterxml.jackson.databind.node.ObjectNode) prop.deepCopy();
            if (!obj.hasNonNull("propertyKey") && obj.hasNonNull("key")) {
                obj.set("propertyKey", obj.get("key"));
            }
            obj.remove("key");
            normalized.add(obj);
        }
        return normalized;
    }

    private String protocol(String value) {
        String protocol = RequestValidation.requiredText(value, "接入协议", 20).toUpperCase(Locale.ROOT);
        if (!Set.of("MQTT", "MODBUS_TCP", "MODBUS_TCP_SERVER").contains(protocol)) throw new BizException("接入协议仅支持 MQTT、MODBUS_TCP 或 MODBUS_TCP_SERVER");
        return protocol;
    }

    private String toPropertiesJson(JsonNode properties) {
        if (properties == null || !properties.isArray() || properties.size() > 200) {
            throw new BizException("物模型属性必须为数组且最多包含 200 项");
        }
        Set<String> keys = new HashSet<>();
        for (JsonNode property : properties) {
            if (!property.isObject()) throw new BizException("每个物模型属性必须为 JSON 对象");
        }
        JsonNode normalized = normalizeProperties(properties);
        for (JsonNode property : normalized) {
            var obj = (com.fasterxml.jackson.databind.node.ObjectNode) property;
            String key = requiredPropertyText(property, "propertyKey", 64);
            if (!keys.add(key)) throw new BizException("物模型属性 Key 不能重复");
            obj.put("propertyKey", key).put("name", requiredPropertyText(property, "name", 128));
            String dataType = requiredPropertyText(property, "dataType", 20).toUpperCase(Locale.ROOT);
            if (!Set.of("NUMBER", "BOOLEAN", "STRING", "ENUM").contains(dataType)) throw new BizException("不支持的物模型数据类型");
            obj.put("dataType", dataType);
            if (property.hasNonNull("unit") && (!property.path("unit").isTextual() || property.path("unit").asText().length() > 32)) {
                throw new BizException("属性单位必须为不超过 32 个字符的字符串");
            }
            for (String field : Set.of("min", "max")) {
                if (property.hasNonNull(field) && (!property.path(field).isNumber() || !Double.isFinite(property.path(field).asDouble()))) {
                    throw new BizException("属性 " + field + " 必须为有限数值");
                }
            }
            if ("NUMBER".equals(dataType)) {
                double min = property.hasNonNull("min") ? property.path("min").asDouble() : 0;
                double max = property.hasNonNull("max") ? property.path("max").asDouble() : 100;
                if (min >= max) throw new BizException("数值属性最小值必须小于最大值（未设置时默认为 0 和 100）");
            }
            if (property.hasNonNull("enumValues")) {
                if (!property.path("enumValues").isArray()) throw new BizException("enumValues 必须为字符串数组");
                for (JsonNode value : property.path("enumValues")) {
                    if (!value.isTextual()) throw new BizException("enumValues 必须为字符串数组");
                }
            }
            if (Set.of("functionCode", "registerAddress", "registerLength", "modbusDataType", "byteOrder", "bitIndex", "scale")
                    .stream().anyMatch(property::hasNonNull)) {
                ModbusPointValidation.validate(property);
            }
        }
        try {
            return objectMapper.writeValueAsString(normalized);
        } catch (JsonProcessingException e) {
            throw new BizException("物模型 JSON 序列化失败");
        }
    }

    private String requiredPropertyText(JsonNode node, String field, int maxLength) {
        if (!node.path(field).isTextual()) throw new BizException("物模型 " + field + " 必须为字符串");
        return RequestValidation.requiredText(node.path(field).asText(), "物模型 " + field, maxLength);
    }

    public Product requireBySn(Long productId) {
        Product product = productMapper.selectById(productId);
        if (product == null) {
            throw BizException.notFound("产品");
        }
        return product;
    }

    public Map<Long, Product> getByIds(Collection<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return productMapper.selectBatchIds(ids).stream()
                .peek(this::fillProperties)
                .collect(Collectors.toMap(Product::getId, Function.identity()));
    }

    private void checkCodeUnique(String code, Long excludeId) {
        if (!StringUtils.hasText(code)) {
            return;
        }
        LambdaQueryWrapper<Product> wrapper = new LambdaQueryWrapper<Product>().eq(Product::getCode, code);
        Product found = productMapper.selectOne(wrapper);
        if (found != null && !found.getId().equals(excludeId)) {
            throw new BizException("产品编码已存在: " + code);
        }
    }

    private void fillProperties(Product product) {
        String json = product.getPropertiesJson();
        if (json != null && !json.isBlank()) {
            try {
                product.setProperties(objectMapper.readTree(json));
                return;
            } catch (JsonProcessingException e) {
                log.warn("parse product properties failed: {}", e.getMessage());
            }
        }
        product.setProperties(objectMapper.createArrayNode());
    }
}
