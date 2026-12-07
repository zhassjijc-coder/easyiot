package com.easyiot.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.easyiot.common.BizException;
import com.easyiot.common.PageVO;
import com.easyiot.common.RequestValidation;
import com.easyiot.entity.AlarmRule;
import com.easyiot.mapper.AlarmRuleMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Locale;
import java.util.Set;

/**
 * 告警规则服务
 */
@Service
@RequiredArgsConstructor
public class AlarmRuleService {

    private final AlarmRuleMapper alarmRuleMapper;
    private final ProductService productService;

    public PageVO<AlarmRule> page(long page, long size) {
        RequestValidation.page(page, size);
        Page<AlarmRule> result = alarmRuleMapper.selectPage(
                new Page<>(page, size), new LambdaQueryWrapper<AlarmRule>().orderByDesc(AlarmRule::getId));
        return PageVO.of(result, r -> r);
    }

    public AlarmRule create(AlarmRule rule) {
        if (rule.getLevel() == null) rule.setLevel("WARN");
        validate(rule);
        rule.setId(null);
        if (rule.getEnabled() == null) {
            rule.setEnabled(true);
        }
        rule.setCreatedAt(System.currentTimeMillis());
        alarmRuleMapper.insert(rule);
        return rule;
    }

    public AlarmRule update(Long id, AlarmRule body) {
        AlarmRule exists = alarmRuleMapper.selectById(id);
        if (exists == null) {
            throw BizException.notFound("告警规则");
        }
        if (body.getName() != null) {
            exists.setName(body.getName());
        }
        if (body.getProductId() != null) {
            exists.setProductId(body.getProductId());
        }
        if (body.getPropertyKey() != null) {
            exists.setPropertyKey(body.getPropertyKey());
        }
        if (body.getOperator() != null) {
            exists.setOperator(body.getOperator());
        }
        if (body.getThreshold() != null) {
            exists.setThreshold(body.getThreshold());
        }
        if (body.getLevel() != null) {
            exists.setLevel(body.getLevel());
        }
        if (body.getEnabled() != null) {
            exists.setEnabled(body.getEnabled());
        }
        if (body.getDescription() != null) {
            exists.setDescription(body.getDescription());
        }
        validate(exists);
        alarmRuleMapper.updateById(exists);
        return exists;
    }

    public void delete(Long id) {
        if (alarmRuleMapper.selectById(id) == null) {
            throw BizException.notFound("告警规则");
        }
        alarmRuleMapper.deleteById(id);
    }

    private void validate(AlarmRule rule) {
        if (!StringUtils.hasText(rule.getName()) || rule.getName().length() > 128) {
            throw new BizException("告警规则名称不能为空且最多 128 个字符");
        }
        if (rule.getProductId() == null || rule.getProductId() < 1) throw new BizException("请选择告警产品");
        if (!StringUtils.hasText(rule.getPropertyKey()) || rule.getPropertyKey().length() > 64) {
            throw new BizException("告警属性不能为空且最多 64 个字符");
        }
        if (rule.getOperator() == null || !Set.of(">", "<", ">=", "<=", "==", "!=").contains(rule.getOperator())) {
            throw new BizException("告警比较运算符不受支持");
        }
        if (rule.getThreshold() == null || !Double.isFinite(rule.getThreshold())) {
            throw new BizException("告警阈值必须是有限数字");
        }
        if (rule.getLevel() == null || !Set.of("INFO", "WARN", "CRITICAL").contains(rule.getLevel().toUpperCase(Locale.ROOT))) {
            throw new BizException("告警级别必须是 INFO、WARN 或 CRITICAL");
        }
        rule.setLevel(rule.getLevel().toUpperCase(Locale.ROOT));
        if (rule.getDescription() != null && rule.getDescription().length() > 512) {
            throw new BizException("告警规则描述最多 512 个字符");
        }
        var product = productService.getById(rule.getProductId());
        boolean numericProperty = false;
        for (var property : product.getProperties()) {
            if (rule.getPropertyKey().equals(property.path("propertyKey").asText())
                    && "NUMBER".equalsIgnoreCase(property.path("dataType").asText())) {
                numericProperty = true;
                break;
            }
        }
        if (!numericProperty) throw new BizException("告警属性必须是产品中已有的数值属性");
    }
}
