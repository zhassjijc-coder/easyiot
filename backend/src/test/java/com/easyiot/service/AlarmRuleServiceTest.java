package com.easyiot.service;

import com.easyiot.common.BizException;
import com.easyiot.entity.AlarmRule;
import com.easyiot.entity.Product;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import com.easyiot.mapper.AlarmRuleMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class AlarmRuleServiceTest {
    private final AlarmRuleMapper rules = mock(AlarmRuleMapper.class);
    private final ProductService products = mock(ProductService.class);
    private final AlarmRuleService service = new AlarmRuleService(rules, products);

    @BeforeEach void product() throws Exception {
        Product product = new Product(); product.setId(1L);
        product.setProperties(new ObjectMapper().readTree("[{\"propertyKey\":\"temperature\",\"dataType\":\"NUMBER\"},{\"propertyKey\":\"running\",\"dataType\":\"BOOLEAN\"}]"));
        when(products.getById(1L)).thenReturn(product);
    }

    @Test void rulesCannotReferenceMissingProducts() {
        when(products.getById(1L)).thenThrow(BizException.notFound("产品"));
        assertThatThrownBy(() -> service.create(valid())).isInstanceOf(BizException.class);
        verify(rules, never()).insert(any(AlarmRule.class));
    }

    @Test void rulesMustReferenceAnExistingNumericProperty() {
        for (String key : List.of("unknown", "running")) {
            AlarmRule rule = valid(); rule.setPropertyKey(key);
            assertThatThrownBy(() -> service.create(rule)).isInstanceOf(BizException.class);
        }
        verify(rules, never()).insert(any(AlarmRule.class));
    }

    private AlarmRule valid() {
        AlarmRule rule = new AlarmRule(); rule.setName("温度告警"); rule.setProductId(1L);
        rule.setPropertyKey("temperature"); rule.setOperator(">"); rule.setThreshold(30d); rule.setLevel("WARN");
        return rule;
    }

    @Test void incompleteAndInvalidRulesCannotBeSaved() {
        List<Consumer<AlarmRule>> invalid = List.of(r -> r.setName(" "), r -> r.setProductId(null),
                r -> r.setPropertyKey(""), r -> r.setOperator("contains"), r -> r.setThreshold(null),
                r -> r.setThreshold(Double.NaN), r -> r.setThreshold(Double.POSITIVE_INFINITY), r -> r.setLevel("ERROR"));
        for (Consumer<AlarmRule> mutation : invalid) {
            AlarmRule rule = valid(); mutation.accept(rule);
            assertThatThrownBy(() -> service.create(rule)).isInstanceOf(BizException.class);
        }
        verify(rules, never()).insert(any(AlarmRule.class));
    }

    @Test void creationDefaultsLevelAndEnabledAndNormalizesValidLevel() {
        AlarmRule first = valid(); first.setLevel(null); first.setEnabled(null);
        assertThat(service.create(first).getLevel()).isEqualTo("WARN");
        assertThat(first.getEnabled()).isTrue();
        AlarmRule second = valid(); second.setLevel("critical");
        assertThat(service.create(second).getLevel()).isEqualTo("CRITICAL");
    }

    @Test void partialUpdatesValidateTheEffectiveRuleAndPreserveOtherFields() {
        AlarmRule exists = valid(); exists.setId(1L); when(rules.selectById(1L)).thenReturn(exists);
        AlarmRule body = new AlarmRule(); body.setEnabled(false);
        assertThat(service.update(1L, body).getThreshold()).isEqualTo(30d);
        assertThat(exists.getEnabled()).isFalse();
        body.setOperator("=");
        assertThatThrownBy(() -> service.update(1L, body)).isInstanceOf(BizException.class);
        verify(rules, times(1)).updateById(any(AlarmRule.class));
    }
}
