package com.easyiot.modbus;

/**
 * Modbus 寄存器字节序(针对 32/64 位数据跨寄存器的字/字节排列),
 * 不同厂家 PLC 大小端适配的关键:
 * <ul>
 *   <li>ABCD - 大端(默认):寄存器字序与字内字节序均为高字节在前</li>
 *   <li>CDAB - 字交换(word swap)</li>
 *   <li>BADC - 字内字节交换(byte swap)</li>
 *   <li>DCBA - 全小端</li>
 * </ul>
 * 记法:A=最高有效字节,D=最低有效字节。
 * 四种排列均为对合变换(应用两次等于恒等),因此解码与编码使用同一置换。
 */
public enum ModbusByteOrder {

    ABCD, CDAB, BADC, DCBA;

    /**
     * 将设备寄存器原始字节(FC03/04 返回的按寄存器序拼接的大端字节)
     * 重排为规范大端字节序(ABCD);编码时(反向)同样调用本方法。
     * 入参与出参等长且为偶数(2/4/8 字节)。
     */
    public byte[] permute(byte[] raw) {
        int n = raw.length;
        byte[] out = new byte[n];
        // 以 2 字节(单寄存器)为单位处理
        int words = n / 2;
        for (int w = 0; w < words; w++) {
            int hi = raw[w * 2];
            int lo = raw[w * 2 + 1];
            switch (this) {
                case ABCD -> {
                    out[w * 2] = (byte) hi;
                    out[w * 2 + 1] = (byte) lo;
                }
                // CDAB: 相邻两个寄存器字交换
                case CDAB -> {
                    int src = (w % 2 == 0) ? w + 1 : w - 1;
                    out[src * 2] = (byte) hi;
                    out[src * 2 + 1] = (byte) lo;
                }
                // BADC: 字内字节交换
                case BADC -> {
                    out[w * 2] = (byte) lo;
                    out[w * 2 + 1] = (byte) hi;
                }
                // DCBA: 全小端(整段字节反序)
                case DCBA -> {
                    int src = words - 1 - w;
                    out[w * 2] = raw[src * 2 + 1];
                    out[w * 2 + 1] = raw[src * 2];
                }
            }
        }
        return out;
    }
}
