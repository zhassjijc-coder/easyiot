package com.easyiot.modbus;

import java.nio.charset.StandardCharsets;

/**
 * Modbus 点位数据类型:定义寄存器字数、字节序解码与编码。
 * 解码输入为 FC03/04 返回的原始寄存器字节(按寄存器序拼接)或 FC01/02 的线圈字节
 * (每线圈 1 字节,0/1);编码输出为按寄存器序写入的原始字节。
 */
public enum ModbusDataType {

    /** 有符号 16 位整数,1 个寄存器 */
    INT16(1, false),
    /** 无符号 16 位整数,1 个寄存器 */
    UINT16(1, false),
    /** 有符号 32 位整数,2 个寄存器 */
    INT32(2, true),
    /** 无符号 32 位整数,2 个寄存器 */
    UINT32(2, true),
    /** 32 位 IEEE754 浮点,2 个寄存器 */
    FLOAT32(2, true),
    /** 有符号 64 位整数,4 个寄存器 */
    INT64(4, true),
    /** 无符号 64 位整数,4 个寄存器 */
    UINT64(4, true),
    /** 布尔量:读线圈字节(FC01/02)或寄存器非 0 判断 */
    BOOL(1, false),
    /** 位提取:取寄存器内 bitIndex 指定位(0 = LSB) */
    BIT(1, false),
    /** 字符串:registerLength * 2 字节 ASCII/UTF-8,截断 NULL */
    STRING(0, false);

    /** 占用的寄存器字数(STRING 除外,由 registerLength 决定) */
    private final int registerCount;

    /** 是否为跨寄存器类型(字节序参数生效) */
    private final boolean multiWord;

    ModbusDataType(int registerCount, boolean multiWord) {
        this.registerCount = registerCount;
        this.multiWord = multiWord;
    }

    public int getRegisterCount() {
        return registerCount;
    }

    public boolean isMultiWord() {
        return multiWord;
    }

    /**
     * 从寄存器原始字节解码属性值
     *
     * @param bytes      寄存器字节(长度 = registerCount * 2)或线圈字节(BOOL,每线圈 1 字节)
     * @param byteOrder  字节序(仅 32/64 位生效)
     * @param bitIndex   BIT 类型的位序号(0 = LSB),其他类型忽略
     */
    public Object decode(byte[] bytes, ModbusByteOrder byteOrder, Integer bitIndex) {
        return switch (this) {
            case INT16 -> (short) ((bytes[0] & 0xFF) << 8 | (bytes[1] & 0xFF));
            case UINT16 -> (bytes[0] & 0xFF) << 8 | (bytes[1] & 0xFF);
            case INT32 -> {
                byte[] b = permute(bytes, byteOrder);
                yield ((b[0] & 0xFF) << 24) | ((b[1] & 0xFF) << 16) | ((b[2] & 0xFF) << 8) | (b[3] & 0xFF);
            }
            case UINT32 -> {
                byte[] b = permute(bytes, byteOrder);
                long raw = ((b[0] & 0xFFL) << 24) | ((b[1] & 0xFFL) << 16) | ((b[2] & 0xFFL) << 8) | (b[3] & 0xFFL);
                yield raw; // long 保存无符号值
            }
            case FLOAT32 -> {
                byte[] b = permute(bytes, byteOrder);
                int bits = ((b[0] & 0xFF) << 24) | ((b[1] & 0xFF) << 16) | ((b[2] & 0xFF) << 8) | (b[3] & 0xFF);
                yield Float.intBitsToFloat(bits);
            }
            case INT64, UINT64 -> {
                byte[] b = permute(bytes, byteOrder);
                long raw = 0L;
                for (byte x : b) {
                    raw = (raw << 8) | (x & 0xFF);
                }
                yield raw; // UINT64 超过 Long.MAX_VALUE 时按有符号 long 输出(遥测为 DOUBLE,精度受限)
            }
            // BOOL: 线圈字节(每线圈 1 字节)非 0,或寄存器值非 0
            case BOOL -> {
                boolean any = false;
                for (byte b : bytes) {
                    if ((b & 0xFF) != 0) {
                        any = true;
                        break;
                    }
                }
                yield any;
            }
            case BIT -> {
                // 取第一个寄存器字的 bitIndex 位(0 = LSB)
                int word = (bytes[0] & 0xFF) << 8 | (bytes[1] & 0xFF);
                int idx = bitIndex == null ? 0 : bitIndex;
                yield (word >> idx) & 0x1;
            }
            case STRING -> {
                String s = new String(bytes, StandardCharsets.UTF_8);
                int end = s.indexOf('\0');
                yield end >= 0 ? s.substring(0, end) : s.trim();
            }
        };
    }

    /**
     * 将属性值编码为寄存器原始字节(按寄存器序写入,用于 FC06/FC16)
     *
     * @param value      Number / Boolean / String
     * @param byteOrder  字节序(仅 32/64 位生效)
     * @param registerCount 期望寄存器字数(STRING 等动态类型按此长度补齐)
     */
    public byte[] encode(Object value, ModbusByteOrder byteOrder, int registerCount) {
        return switch (this) {
            case INT16 -> {
                short v = ((Number) value).shortValue();
                yield new byte[]{(byte) (v >> 8), (byte) v};
            }
            case UINT16 -> {
                int v = ((Number) value).intValue() & 0xFFFF;
                yield new byte[]{(byte) (v >> 8), (byte) v};
            }
            case INT32, UINT32 -> {
                int v = ((Number) value).intValue();
                byte[] canonical = {(byte) (v >> 24), (byte) (v >> 16), (byte) (v >> 8), (byte) v};
                yield permute(canonical, byteOrder);
            }
            case FLOAT32 -> {
                int bits = Float.floatToIntBits(((Number) value).floatValue());
                byte[] canonical = {(byte) (bits >> 24), (byte) (bits >> 16), (byte) (bits >> 8), (byte) bits};
                yield permute(canonical, byteOrder);
            }
            case INT64, UINT64 -> {
                long v = ((Number) value).longValue();
                byte[] canonical = new byte[8];
                for (int i = 0; i < 8; i++) {
                    canonical[i] = (byte) (v >> (8 * (7 - i)));
                }
                yield permute(canonical, byteOrder);
            }
            case BOOL -> {
                boolean on = value instanceof Boolean b ? b : value instanceof Number n && n.doubleValue() != 0;
                yield new byte[]{(byte) (on ? 1 : 0), 0};
            }
            case BIT -> {
                boolean on = value instanceof Boolean b ? b : value instanceof Number n && n.doubleValue() != 0;
                yield new byte[]{0, (byte) (on ? 1 : 0)}; // BIT 写入应优先用 encodeBit 做读改写
            }
            case STRING -> {
                byte[] src = String.valueOf(value).getBytes(StandardCharsets.UTF_8);
                int len = Math.max(registerCount * 2, 2);
                byte[] out = new byte[len];
                System.arraycopy(src, 0, out, 0, Math.min(src.length, len));
                yield out;
            }
        };
    }

    /**
     * BIT 类型带位序号编码:返回第一个寄存器字的值(bitIndex 位置 1 或清 0)
     */
    public int encodeBit(int currentWord, Object value, Integer bitIndex) {
        int idx = bitIndex == null ? 0 : bitIndex;
        boolean on = value instanceof Boolean b ? b : value instanceof Number n && n.doubleValue() != 0;
        return on ? (currentWord | (1 << idx)) : (currentWord & ~(1 << idx));
    }

    private static byte[] permute(byte[] bytes, ModbusByteOrder byteOrder) {
        return byteOrder == null ? bytes : byteOrder.permute(bytes);
    }

    /**
     * 按数据类型推算寄存器字数(未显式配置 registerLength 时)
     */
    public int inferRegisterCount(Integer configuredLength) {
        if (configuredLength != null && configuredLength > 0) {
            return configuredLength;
        }
        return this == STRING ? 4 : registerCount;
    }
}
