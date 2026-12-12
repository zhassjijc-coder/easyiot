package com.easyiot.modbus;

import com.easyiot.common.RawProtocolLogger;

import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 极简 Modbus TCP 主站客户端(自研协议栈,无第三方依赖):
 * MBAP 头(事务ID 2B + 协议ID 2B=0 + 长度 2B + unitId 1B)+ PDU。
 * 支持功能码:FC01 读线圈 / FC02 读离散输入 / FC03 读保持寄存器 / FC04 读输入寄存器
 * / FC05 写单线圈 / FC06 写单寄存器 / FC16 写多寄存器。
 * 主动连接按需创建，设备主动接入时复用已有会话。单次请求-应答串行。
 */
public class ModbusTcpClient implements Closeable {

    public static final int FC_READ_COILS = 1;
    public static final int FC_READ_DISCRETE_INPUTS = 2;
    public static final int FC_READ_HOLDING_REGISTERS = 3;
    public static final int FC_READ_INPUT_REGISTERS = 4;
    public static final int FC_WRITE_SINGLE_COIL = 5;
    public static final int FC_WRITE_SINGLE_REGISTER = 6;
    public static final int FC_WRITE_MULTIPLE_REGISTERS = 16;

    public static final int DEFAULT_TIMEOUT_MS = 2500;
    /** FC16 单次最多写 120 个寄存器(协议上限 123,留裕量) */
    private static final int MAX_WRITE_REGISTERS = 120;

    /** A reverse connection supplies whole MBAP frames. Its lifetime belongs to the listener. */
    interface Transport {
        byte[] exchange(byte[] request, int timeoutMs) throws IOException;
        void disconnect();
        int heartbeatPrefix();
    }

    private final Transport transport;
    private final String host;
    private final int port;
    private final int timeoutMs;
    private Socket socket;
    private DataInputStream in;
    private DataOutputStream out;
    private int transactionId = 0;

    public ModbusTcpClient(String host, int port) {
        this(host, port, DEFAULT_TIMEOUT_MS);
    }

    public ModbusTcpClient(String host, int port, int timeoutMs) {
        this(host, port, timeoutMs, null);
    }

    ModbusTcpClient(String host, int port, int timeoutMs, Transport transport) {
        if (timeoutMs < 1 || timeoutMs > 60000) throw new IllegalArgumentException("Modbus timeoutMs must be 1..60000");
        this.transport = transport;
        this.host = host;
        this.port = port;
        this.timeoutMs = timeoutMs;
    }

    private void connect() throws IOException {
        socket = new Socket();
        socket.connect(new InetSocketAddress(host, port), timeoutMs);
        socket.setSoTimeout(timeoutMs);
        socket.setTcpNoDelay(true);
        in = new DataInputStream(socket.getInputStream());
        out = new DataOutputStream(socket.getOutputStream());
    }

    @Override
    public void close() {
        try {
            if (socket != null) {
                socket.close();
            }
        } catch (IOException ignored) {
            // 关闭失败无需处理
        }
        socket = null;
        in = null;
        out = null;
    }

    /**
     * 读取线圈(FC01)或离散输入(FC02)
     */
    public boolean[] readBits(int functionCode, int unitId, int startAddress, int count) throws IOException {
        if (!isReadBitsFc(functionCode)) {
            throw new IOException("invalid bit read function code: " + functionCode);
        }
        validateRange(startAddress, count);
        if (count < 1 || count > 2000) {
            throw new IOException("bit count out of range: " + count);
        }
        byte[] pdu = request(functionCode, unitId, new byte[]{
                (byte) (startAddress >> 8), (byte) startAddress,
                (byte) (count >> 8), (byte) count});
        int expectedBytes = (count + 7) / 8;
        if (pdu.length != 2 + expectedBytes || (pdu[1] & 0xFF) != expectedBytes) {
            throw new IOException("truncated bit response");
        }
        boolean[] bits = new boolean[count];
        for (int i = 0; i < count; i++) {
            bits[i] = (pdu[2 + i / 8] & (1 << (i % 8))) != 0;
        }
        return bits;
    }

    /**
     * 读取保持寄存器(FC03)或输入寄存器(FC04),返回寄存器字数组(无符号 0~65535)
     */
    public int[] readRegisters(int functionCode, int unitId, int startAddress, int count) throws IOException {
        if (functionCode != FC_READ_HOLDING_REGISTERS && functionCode != FC_READ_INPUT_REGISTERS) {
            throw new IOException("invalid register read function code: " + functionCode);
        }
        validateRange(startAddress, count);
        if (count < 1 || count > 125) {
            throw new IOException("register count out of range: " + count);
        }
        byte[] pdu = request(functionCode, unitId, new byte[]{
                (byte) (startAddress >> 8), (byte) startAddress,
                (byte) (count >> 8), (byte) count});
        if (pdu.length != 2 + count * 2 || (pdu[1] & 0xFF) != count * 2) {
            throw new IOException("truncated register response");
        }
        int[] registers = new int[count];
        for (int i = 0; i < count; i++) {
            registers[i] = (pdu[2 + i * 2] & 0xFF) << 8 | (pdu[3 + i * 2] & 0xFF);
        }
        return registers;
    }

    /**
     * 写单线圈(FC05)
     */
    public void writeSingleCoil(int unitId, int address, boolean on) throws IOException {
        validateRange(address, 1);
        int value = on ? 0xFF00 : 0x0000;
        request(FC_WRITE_SINGLE_COIL, unitId, new byte[]{
                (byte) (address >> 8), (byte) address,
                (byte) (value >> 8), (byte) value});
    }

    /**
     * 写单寄存器(FC06)
     */
    public void writeSingleRegister(int unitId, int address, int value) throws IOException {
        validateRange(address, 1);
        if (value < 0 || value > 0xFFFF) {
            throw new IOException("register value out of range: " + value);
        }
        request(FC_WRITE_SINGLE_REGISTER, unitId, new byte[]{
                (byte) (address >> 8), (byte) address,
                (byte) (value >> 8), (byte) value});
    }

    /**
     * 写多寄存器(FC16,超过 120 个自动分片)
     */
    public void writeMultipleRegisters(int unitId, int startAddress, int[] values) throws IOException {
        if (values == null) {
            throw new IOException("register values cannot be null");
        }
        validateRange(startAddress, values.length);
        for (int value : values) {
            if (value < 0 || value > 0xFFFF) {
                throw new IOException("register value out of range: " + value);
            }
        }
        int offset = 0;
        while (offset < values.length) {
            int len = Math.min(MAX_WRITE_REGISTERS, values.length - offset);
            byte[] data = new byte[len * 2];
            for (int i = 0; i < len; i++) {
                data[i * 2] = (byte) (values[offset + i] >> 8);
                data[i * 2 + 1] = (byte) values[offset + i];
            }
            byte[] req = new byte[5 + data.length];
            req[0] = (byte) ((startAddress + offset) >> 8);
            req[1] = (byte) (startAddress + offset);
            req[2] = (byte) (len >> 8);
            req[3] = (byte) len;
            // 标准 FC16 PDU: 起始(2) + 数量(2) + byteCount(1, 单字节) + 数据
            req[4] = (byte) data.length;
            System.arraycopy(data, 0, req, 5, data.length);
            request(FC_WRITE_MULTIPLE_REGISTERS, unitId, req);
            offset += len;
        }
    }

    /**
     * 发送请求并返回响应 PDU(功能码 + 数据),自动校验事务 ID 与异常码。
     * PDU = 功能码 + 请求数据:此处统一拼装功能码字节,调用方只传数据部分。
     */
    private synchronized byte[] request(int functionCode, int unitId, byte[] pduRequest) throws IOException {
        if (unitId < 0 || unitId > 255) {
            throw new IOException("unit id out of range: " + unitId);
        }
        try {
            return exchange(functionCode, unitId, pduRequest);
        } catch (IOException e) {
            // 半帧/超时后丢弃连接,后续请求不得消费遗留响应。
            if (transport != null) transport.disconnect();
            else close();
            throw e;
        }
    }

    private byte[] exchange(int functionCode, int unitId, byte[] pduRequest) throws IOException {
        if (transport == null && (socket == null || !socket.isConnected())) {
            close();
            connect();
        }
        int txId = ++transactionId & 0xFFFF;
        // Reserve the first two heartbeat bytes so a reply is never ambiguous at a frame boundary.
        if (transport != null && txId == transport.heartbeatPrefix()) txId = ++transactionId & 0xFFFF;
        int length = 1 + 1 + pduRequest.length; // unitId + functionCode + PDU 数据
        byte[] adu = new byte[8 + pduRequest.length];
        adu[0] = (byte) (txId >> 8);
        adu[1] = (byte) txId;
        adu[2] = 0; // 协议 ID 固定 0
        adu[3] = 0;
        adu[4] = (byte) (length >> 8);
        adu[5] = (byte) length;
        adu[6] = (byte) unitId;
        adu[7] = (byte) functionCode; // PDU 首字节 = 功能码
        System.arraycopy(pduRequest, 0, adu, 8, pduRequest.length);
        RawProtocolLogger.modbus(host + ":" + port, unitId, true, adu);
        byte[] mbap;
        if (transport == null) {
            out.write(adu);
            out.flush();
            mbap = new byte[7];
            in.readFully(mbap);
        } else {
            mbap = transport.exchange(adu, timeoutMs);
        }
        int respTxId = (mbap[0] & 0xFF) << 8 | (mbap[1] & 0xFF);
        int protocolId = (mbap[2] & 0xFF) << 8 | (mbap[3] & 0xFF);
        int respLength = (mbap[4] & 0xFF) << 8 | (mbap[5] & 0xFF);
        int respUnitId = mbap[6] & 0xFF;
        if (respTxId != txId || protocolId != 0 || respUnitId != unitId) {
            throw new IOException("unexpected MBAP header: txId=" + respTxId + " protocol=" + protocolId);
        }
        if (respLength < 2 || respLength > 254) {
            throw new IOException("invalid MBAP length: " + respLength);
        }
        byte[] respAdu;
        if (transport == null) {
            respAdu = Arrays.copyOf(mbap, 6 + respLength);
            in.readFully(respAdu, 7, respLength - 1);
        } else {
            respAdu = mbap;
        }
        byte[] pdu = Arrays.copyOfRange(respAdu, 7, respAdu.length);
        RawProtocolLogger.modbus(host + ":" + port, respUnitId, false, respAdu);
        if ((pdu[0] & 0xFF) != functionCode) {
            if ((pdu[0] & 0xFF) == (functionCode | 0x80)) {
                int exCode = pdu.length > 1 ? pdu[1] & 0xFF : -1;
                throw new IOException("modbus exception fc=" + functionCode + " code=" + exCode);
            }
            throw new IOException("unexpected function code in response: " + (pdu[0] & 0xFF)
                    + " (unitId=" + respUnitId + ")");
        }
        if (functionCode == FC_WRITE_SINGLE_COIL || functionCode == FC_WRITE_SINGLE_REGISTER
                || functionCode == FC_WRITE_MULTIPLE_REGISTERS) {
            byte[] expected = Arrays.copyOf(pduRequest, 4);
            if (pdu.length != 5 || !Arrays.equals(expected, Arrays.copyOfRange(pdu, 1, pdu.length))) {
                throw new IOException("invalid write acknowledgement");
            }
        }
        return pdu;
    }

    private static void validateRange(int address, int count) throws IOException {
        if (address < 0 || address > 0xFFFF || count < 1 || (long) address + count > 65536) {
            throw new IOException("address range out of bounds: " + address + "/" + count);
        }
    }

    /**
     * 将一段连续寄存器原始字节按点位切分解码的辅助结构(轮询器批量读使用)
     */
    public record RegisterBlock(int functionCode, int startAddress, int[] registers) {
        /**
         * 取 [offset, offset+wordCount) 区间的寄存器并拼为大端字节
         */
        public byte[] bytesAt(int offset, int wordCount) {
            byte[] bytes = new byte[wordCount * 2];
            for (int i = 0; i < wordCount; i++) {
                int r = registers[offset + i];
                bytes[i * 2] = (byte) (r >> 8);
                bytes[i * 2 + 1] = (byte) r;
            }
            return bytes;
        }
    }

    /**
     * 工具:判断功能码是否为读位类(FC01/FC02)
     */
    public static boolean isReadBitsFc(int fc) {
        return fc == FC_READ_COILS || fc == FC_READ_DISCRETE_INPUTS;
    }

    /**
     * 工具:按功能码批量读并按起始地址升序返回块列表(供轮询器分组使用)
     */
    public static List<RegisterBlock> readBlocks(ModbusTcpClient client, int unitId, int functionCode,
                                                 List<int[]> ranges) throws IOException {
        List<RegisterBlock> blocks = new ArrayList<>();
        for (int[] range : ranges) { // range = {start, count}
            if (isReadBitsFc(functionCode)) {
                boolean[] bits = client.readBits(functionCode, unitId, range[0], range[1]);
                int[] regs = new int[bits.length];
                for (int i = 0; i < bits.length; i++) {
                    regs[i] = bits[i] ? 1 : 0;
                }
                blocks.add(new RegisterBlock(functionCode, range[0], regs));
            } else {
                blocks.add(new RegisterBlock(functionCode, range[0],
                        client.readRegisters(functionCode, unitId, range[0], range[1])));
            }
        }
        return blocks;
    }
}
