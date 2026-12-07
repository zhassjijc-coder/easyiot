package com.easyiot.modbus;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 产品物模型属性上的 Modbus 采集点映射(存储在 properties JSON 每项的可选字段):
 * <pre>
 * {
 *   "propertyKey": "temperature", "name": "温度", "dataType": "NUMBER",
 *   "functionCode": 3,            // 1|2|3|4 读,写命令时 BOOLEAN 用 FC05、数值用 FC06/FC16
 *   "registerAddress": 0,         // 寄存器/线圈起始地址
 *   "registerLength": 2,          // 寄存器字数(可选,默认按数据类型推算)
 *   "modbusDataType": "FLOAT32",  // INT16/UINT16/INT32/UINT32/FLOAT32/INT64/UINT64/BOOL/BIT/STRING
 *   "byteOrder": "ABCD",          // 32/64 位类型生效
 *   "bitIndex": 0,                // BIT 类型:寄存器内位序号(0=LSB)
 *   "scale": 0.1                  // 可选:解码后 value = raw × scale(编码时反向)
 * }
 * </pre>
 */
public record ModbusPointMapping(
        String propertyKey,
        int functionCode,
        int registerAddress,
        int registerLength,
        ModbusDataType dataType,
        ModbusByteOrder byteOrder,
        Integer bitIndex,
        Double scale) {

    public static ModbusPointMapping fromJson(JsonNode prop) {
        JsonNode fcNode = prop.get("functionCode");
        JsonNode addrNode = prop.get("registerAddress");
        if (fcNode == null || !fcNode.canConvertToInt()
                || addrNode == null || !addrNode.canConvertToInt()) {
            return null; // 未配置 Modbus 点位的属性(纯 MQTT 展示属性等)跳过
        }
        String key = prop.hasNonNull("propertyKey") ? prop.get("propertyKey").asText()
                : prop.hasNonNull("key") ? prop.get("key").asText() : null;
        if (key == null || key.isBlank()) {
            return null;
        }
        int fc = fcNode.asInt();
        if (fc < 1 || fc > 4) {
            return null;
        }
        ModbusDataType type = parseDataType(prop.get("modbusDataType"));
        ModbusByteOrder order = parseByteOrder(prop.get("byteOrder"));
        Integer bitIndex = prop.hasNonNull("bitIndex") && prop.get("bitIndex").canConvertToInt()
                ? prop.get("bitIndex").asInt() : null;
        Double scale = prop.hasNonNull("scale") && prop.get("scale").isNumber()
                ? prop.get("scale").asDouble() : null;
        Integer configuredLength = prop.hasNonNull("registerLength") && prop.get("registerLength").canConvertToInt()
                ? prop.get("registerLength").asInt() : null;
        return new ModbusPointMapping(
                key,
                fc,
                addrNode.asInt(),
                type.inferRegisterCount(configuredLength),
                type,
                order,
                bitIndex,
                scale);
    }

    private static ModbusDataType parseDataType(JsonNode node) {
        if (node != null && node.isTextual()) {
            try {
                return ModbusDataType.valueOf(node.asText().trim().toUpperCase());
            } catch (IllegalArgumentException ignored) {
                // 非法类型回退 UINT16
            }
        }
        return ModbusDataType.UINT16;
    }

    private static ModbusByteOrder parseByteOrder(JsonNode node) {
        if (node != null && node.isTextual()) {
            try {
                return ModbusByteOrder.valueOf(node.asText().trim().toUpperCase());
            } catch (IllegalArgumentException ignored) {
                // 非法字节序回退 ABCD
            }
        }
        return ModbusByteOrder.ABCD;
    }

    public boolean decodeWithScale() {
        return scale != null && scale != 0d;
    }

    /** 解码后的值(应用 scale:displayed = raw × scale,如寄存器 555 × 0.1 = 55.5) */
    public Object applyScale(Object value) {
        if (!decodeWithScale() || !(value instanceof Number number)) {
            return value;
        }
        return number.doubleValue() * scale;
    }

    /** 写入前的值(应用 scale 反向:raw = value / scale) */
    public Object revertScale(Object value) {
        if (!decodeWithScale() || !(value instanceof Number number)) {
            return value;
        }
        return number.doubleValue() / scale;
    }
}
