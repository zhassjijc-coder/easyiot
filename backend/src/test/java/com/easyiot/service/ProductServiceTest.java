package com.easyiot.service;

import com.easyiot.common.BizException;
import com.easyiot.entity.Product;
import com.easyiot.mapper.AlarmRuleMapper;
import com.easyiot.mapper.DeviceMapper;
import com.easyiot.mapper.ProductMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ProductServiceTest {
    private final ProductMapper products = mock(ProductMapper.class);
    private final DeviceMapper devices = mock(DeviceMapper.class);
    private final AlarmRuleMapper rules = mock(AlarmRuleMapper.class);
    private final ObjectMapper json = new ObjectMapper();
    private final ProductService service = new ProductService(products, json, devices, rules);

    private Product product() {
        Product product = new Product(); product.setId(5L); product.setName("Sensor"); product.setCode("SENSOR");
        product.setProtocol("MQTT"); product.setPropertiesJson("[]");
        when(products.selectById(5L)).thenReturn(product);
        return product;
    }

    @Test
    void createNormalizesProtocolAndPersistsParsedPropertiesIgnoringRawJson() throws Exception {
        Product body = new Product(); body.setName(" Sensor "); body.setCode(" SENSOR "); body.setProtocol(" mqtt ");
        body.setPropertiesJson("{\"invalid\":true}");
        body.setProperties(json.readTree("[{\"key\":\" temperature \",\"name\":\" 温度 \",\"dataType\":\"number\"}]"));
        doAnswer(call -> { Product created = call.getArgument(0); created.setId(5L); when(products.selectById(5L)).thenReturn(created); return 1; })
                .when(products).insert(any(Product.class));
        Product created = service.create(body);
        assertThat(created.getName()).isEqualTo("Sensor"); assertThat(created.getCode()).isEqualTo("SENSOR");
        assertThat(created.getProtocol()).isEqualTo("MQTT");
        assertThat(created.getProperties().get(0).path("propertyKey").asText()).isEqualTo("temperature");
        assertThat(created.getProperties().get(0).has("key")).isFalse();
        assertThat(created.getProperties().get(0).path("dataType").asText()).isEqualTo("NUMBER");
        assertThat(json.writeValueAsString(created)).doesNotContain("propertiesJson");
    }

    @Test
    void rejectsInvalidMetadataAndPreservesEntityOnInvalidPartialUpdate() {
        Product body = new Product(); body.setName(" "); body.setCode("CODE");
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class);
        body.setName("Name"); body.setCode("x".repeat(65));
        assertThatThrownBy(() -> service.create(body)).isInstanceOf(BizException.class);
        Product existing = product(); body.setName("Changed"); body.setCode(null); body.setProtocol("FTP");
        assertThatThrownBy(() -> service.update(5L, body)).isInstanceOf(BizException.class);
        assertThat(existing.getName()).isEqualTo("Sensor");
        verify(products, never()).insert(any(Product.class)); verify(products, never()).updateById(any(Product.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "[null]", "[{\"name\":\"T\",\"dataType\":\"NUMBER\"}]",
            "[{\"propertyKey\":\"t\",\"name\":\"T\",\"dataType\":\"OBJECT\"}]",
            "[{\"propertyKey\":\"t\",\"name\":\"T\",\"dataType\":\"NUMBER\",\"min\":100,\"max\":100}]",
            "[{\"propertyKey\":\"t\",\"name\":\"T\",\"dataType\":\"NUMBER\",\"min\":200}]",
            "[{\"propertyKey\":\"t\",\"name\":\"T\",\"dataType\":\"NUMBER\",\"max\":\"100\"}]",
            "[{\"propertyKey\":\"t\",\"name\":\"T\",\"dataType\":\"ENUM\",\"enumValues\":[1]}]",
            "[{\"propertyKey\":\"t\",\"name\":\"T\",\"dataType\":\"NUMBER\"},{\"key\":\"t\",\"name\":\"T2\",\"dataType\":\"NUMBER\"}]",
            "[{\"propertyKey\":\"t\",\"name\":\"T\",\"dataType\":\"NUMBER\",\"functionCode\":3,\"registerAddress\":70000}]"})
    void rejectsMalformedModelsBeforeReplacingExistingProperties(String input) throws Exception {
        Product existing = product();
        assertThatThrownBy(() -> service.saveProperties(5L, json.readTree(input))).isInstanceOf(BizException.class);
        assertThat(existing.getPropertiesJson()).isEqualTo("[]");
        verify(products, never()).updateById(any(Product.class));
    }

    @Test
    void preventsProductDeletionWhileDevicesOrRulesReferenceIt() {
        product(); when(devices.selectCount(any())).thenReturn(1L);
        assertThatThrownBy(() -> service.delete(5L)).isInstanceOf(BizException.class).hasMessageContaining("设备");
        when(devices.selectCount(any())).thenReturn(0L); when(rules.selectCount(any())).thenReturn(1L);
        assertThatThrownBy(() -> service.delete(5L)).isInstanceOf(BizException.class).hasMessageContaining("规则");
        verify(products, never()).deleteById(5L);
        when(rules.selectCount(any())).thenReturn(0L); service.delete(5L);
        verify(products).deleteById(5L);
    }

    @Test
    void rejectsInvalidPaginationWithoutSelectingAllRows() {
        assertThatThrownBy(() -> service.page(0, 10, null)).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.page(1, -1, null)).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.page(1, 501, null)).isInstanceOf(BizException.class);
        verifyNoInteractions(products);
    }
}
