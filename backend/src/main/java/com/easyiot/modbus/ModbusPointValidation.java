package com.easyiot.modbus;

import com.easyiot.common.BizException;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.Locale;

/** Validates mappings before they can be saved or passed to the protocol decoder. */
public final class ModbusPointValidation {
    private ModbusPointValidation() {}

    public static void validate(JsonNode point) {
        if (point == null || !point.isObject()) throw new BizException("Modbus 点位必须是对象");
        int fc = integer(point, "functionCode", 1, 4, null);
        int address = integer(point, "registerAddress", 0, 65535, null);
        ModbusDataType type = enumValue(point, "modbusDataType", ModbusDataType.class, ModbusDataType.UINT16);
        enumValue(point, "byteOrder", ModbusByteOrder.class, ModbusByteOrder.ABCD);
        int length = integer(point, "registerLength", 1, ModbusTcpClient.isReadBitsFc(fc) ? 2000 : 125,
                type.inferRegisterCount(null));
        if (length < type.getRegisterCount() || (long) address + length > 65536) {
            throw new BizException("Modbus 点位寄存器长度不足或超出地址范围");
        }
        integer(point, "bitIndex", 0, 15, 0);
        JsonNode scale = point.get("scale");
        if (scale != null && !scale.isNull() && (!scale.isNumber() || !Double.isFinite(scale.doubleValue()))) {
            throw new BizException("Modbus 点位 scale 必须是有限数字");
        }
    }

    private static int integer(JsonNode point, String key, int min, int max, Integer fallback) {
        JsonNode node = point.get(key);
        if ((node == null || node.isNull()) && fallback != null) return fallback;
        if (node == null || !node.isIntegralNumber() || !node.canConvertToInt()
                || node.intValue() < min || node.intValue() > max) {
            throw new BizException("Modbus 点位 " + key + " 必须是 " + min + " 到 " + max + " 的整数");
        }
        return node.intValue();
    }

    private static <E extends Enum<E>> E enumValue(JsonNode point, String key, Class<E> type, E fallback) {
        JsonNode node = point.get(key);
        if (node == null || node.isNull()) return fallback;
        try {
            if (node.isTextual()) return Enum.valueOf(type, node.textValue().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) { }
        throw new BizException("Modbus 点位 " + key + " 不支持该值");
    }
}
