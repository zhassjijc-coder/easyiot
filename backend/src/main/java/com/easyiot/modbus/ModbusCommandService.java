package com.easyiot.modbus;

import com.easyiot.common.BizException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * MODBUS_TCP 网关命令下发(按通道点位映射写寄存器):
 * command=setProperty 且 params 为 {propertyKey: value} 时,按点位映射写寄存器
 * (BOOLEAN→FC05 写线圈;数值→FC06 单寄存器 / FC16 多寄存器,按 modbusDataType 编码,
 * 含字节序与 scale 反向)。无映射、只读点位或不支持的命令明确返回错误。
 * 主动连接用完即关，反向连接由网关持有并与轮询任务共用。
 */
@Slf4j
@Service
public class ModbusCommandService {

    /**
     * 下发命令,返回 messageId(与 MQTT 命令路径响应结构一致)
     *
     * @param sn       设备 SN(日志)
     * @param host     网关 config 中的从站地址
     * @param port     网关 config 中的从站端口
     * @param unitId   网关 config 中的从站地址(unit id)
     * @param mappings 通道点位映射
     */
    public Map<String, Object> sendCommand(String sn, String host, int port, int unitId,
                                           List<ModbusPointMapping> mappings,
                                           String command, Map<String, Object> params) {
        return sendCommand(sn, host, port, unitId, mappings, command, params, ModbusTcpClient.DEFAULT_TIMEOUT_MS);
    }

    public Map<String, Object> sendCommand(String sn, String host, int port, int unitId,
                                         List<ModbusPointMapping> mappings,
                                         String command, Map<String, Object> params, int timeoutMs) {
        try (ModbusTcpClient client = new ModbusTcpClient(host, port, timeoutMs)) {
            return sendCommand(sn, client, unitId, mappings, command, params);
        }
    }

    public Map<String, Object> sendCommand(String sn, ModbusTcpClient client, int unitId,
                                           List<ModbusPointMapping> mappings, String command, Map<String, Object> params) {
        String messageId = UUID.randomUUID().toString().replace("-", "");
        if (!"setProperty".equals(command)) throw new BizException("Modbus 仅支持 setProperty 点位写入命令");
        // Keep bit read-modify-write and multi-point commands atomic relative to other requests.
        synchronized (client) {
            writeProperties(sn, client, unitId, mappings, params);
        }
        return Map.of("messageId", messageId);
    }

    private void writeProperties(String sn, ModbusTcpClient client, int unitId,
                                 List<ModbusPointMapping> mappings, Map<String, Object> params) {
        if (params == null || params.isEmpty()) {
            throw new BizException("Modbus setProperty 参数不能为空");
        }
        Map<String, ModbusPointMapping> mappingsByKey = new LinkedHashMap<>();
        for (ModbusPointMapping mapping : mappings) {
            mappingsByKey.put(mapping.propertyKey(), mapping);
        }
        List<WriteRequest> writable = new ArrayList<>();
        for (Map.Entry<String, Object> entry : params.entrySet()) {
            ModbusPointMapping mapping = mappingsByKey.get(entry.getKey());
            if (mapping == null) {
                throw new BizException("Modbus 点位未配置: " + entry.getKey());
            }
            if (mapping.functionCode() == 2 || mapping.functionCode() == 4) {
                throw new BizException("Modbus 点位只读，不能写入: " + entry.getKey());
            }
            if (mapping.functionCode() != 1 && mapping.functionCode() != 3) {
                throw new BizException("Modbus 点位功能码不支持写入: " + entry.getKey());
            }
            Object value = entry.getValue();
            if (value == null) throw new BizException("Modbus 点位值不能为空: " + entry.getKey());
            boolean bit = mapping.functionCode() == 1 || mapping.dataType() == ModbusDataType.BOOL || mapping.dataType() == ModbusDataType.BIT;
            if (bit && (!(value instanceof Boolean) && !(value instanceof Number)
                    || value instanceof Number number && !Double.isFinite(number.doubleValue()))) {
                throw new BizException("Modbus 开关点位值必须是布尔值或有限数字: " + entry.getKey());
            }
            int[] words = null;
            if (mapping.functionCode() == 3 && mapping.dataType() != ModbusDataType.BIT) {
                if (mapping.dataType() == ModbusDataType.BOOL) {
                    words = new int[]{on(value) ? 1 : 0};
                } else {
                    Object scaled = mapping.revertScale(value);
                    if (mapping.dataType() != ModbusDataType.STRING
                            && (!(scaled instanceof Number number) || !Double.isFinite(number.doubleValue()))) {
                        throw new BizException("Modbus 数值点位需要有限数字: " + entry.getKey());
                    }
                    words = toWords(mapping.dataType().encode(scaled, mapping.byteOrder(), mapping.registerLength()));
                    if (words.length > 120) throw new BizException("Modbus 单次写入最多 120 个寄存器");
                }
            }
            // Prepare every request before network I/O: an invalid later property cannot partially apply an earlier one.
            writable.add(new WriteRequest(mapping, value, words));
        }
        try {
            for (WriteRequest request : writable) {
                ModbusPointMapping mapping = request.mapping();
                Object value = request.value();
                if (mapping.functionCode() == 1) {
                    boolean on = on(value);
                    client.writeSingleCoil(unitId, mapping.registerAddress(), on); // FC05
                    log.info("modbus FC05 write coil: device={}, addr={}, on={}, property={}",
                            sn, mapping.registerAddress(), on, mapping.propertyKey());
                } else if (mapping.dataType() == ModbusDataType.BIT) {
                    // 读改写:读当前寄存器字,置/清指定位后 FC06 写回
                    int[] regs = client.readRegisters(
                            ModbusTcpClient.FC_READ_HOLDING_REGISTERS, unitId, mapping.registerAddress(), 1);
                    int word = mapping.dataType().encodeBit(
                            regs[0], value, mapping.bitIndex());
                    client.writeSingleRegister(unitId, mapping.registerAddress(), word);
                    log.info("modbus FC06 write bit: device={}, addr={}, bit={}, property={}",
                            sn, mapping.registerAddress(), mapping.bitIndex(), mapping.propertyKey());
                } else {
                    int[] registers = request.words();
                    if (registers.length == 1) {
                        client.writeSingleRegister(unitId, mapping.registerAddress(), registers[0]); // FC06
                    } else {
                        client.writeMultipleRegisters(unitId, mapping.registerAddress(), registers); // FC16
                    }
                    log.info("modbus write registers: device={}, fc={}, addr={}, words={}, value={}, property={}",
                            sn, registers.length == 1 ? 6 : 16,
                            mapping.registerAddress(), registers.length, value, mapping.propertyKey());
                }
            }
        } catch (IOException e) {
            log.error("modbus setProperty failed: device={} - {}", sn, e.getMessage());
            throw new BizException(503, "Modbus 写入未确认，请先核对设备状态。 " + e.getMessage());
        }
    }

    private record WriteRequest(ModbusPointMapping mapping, Object value, int[] words) {}

    private static boolean on(Object value) {
        return value instanceof Boolean b ? b : value instanceof Number n && n.doubleValue() != 0;
    }

    /**
     * 原始字节(按寄存器序)转寄存器字数组
     */
    private int[] toWords(byte[] raw) {
        int[] registers = new int[raw.length / 2];
        for (int i = 0; i < registers.length; i++) {
            registers[i] = (raw[i * 2] & 0xFF) << 8 | (raw[i * 2 + 1] & 0xFF);
        }
        return registers;
    }
}
