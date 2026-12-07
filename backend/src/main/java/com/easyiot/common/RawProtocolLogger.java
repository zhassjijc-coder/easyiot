package com.easyiot.common;

import lombok.extern.slf4j.Slf4j;

import java.nio.charset.StandardCharsets;

/**
 * 设备原始报文日志(独立 logger: DEVICE_RAW -> logs/{yyyy-MM-dd}/device-raw.log)。
 * 记录 Modbus TCP 原始帧(十六进制)与 MQTT 收发的原始报文,便于设备联调与问题回溯。
 */
@Slf4j
public final class RawProtocolLogger {

    /** 独立 logger 名,logback 中单独落盘到 device-raw.log */
    public static final String LOGGER_NAME = "DEVICE_RAW";

    private static final org.slf4j.Logger RAW = org.slf4j.LoggerFactory.getLogger(LOGGER_NAME);

    /** 单条报文最大打印字符数,防止大报文刷爆日志 */
    private static final int MAX_TEXT = 2048;

    private RawProtocolLogger() {
    }

    /**
     * Modbus TCP 原始帧
     *
     * @param remote  远端地址(host:port)
     * @param unitId  从站号
     * @param tx      true=平台发出(TX),false=平台收到(RX)
     * @param adu     完整 ADU/MBAP+PDU 字节
     */
    public static void modbus(String remote, int unitId, boolean tx, byte[] adu) {
        if (!RAW.isInfoEnabled()) {
            return;
        }
        RAW.info("MODBUS {} {} unitId={} hex={}", tx ? "TX->" : "<-RX", remote, unitId, hex(adu));
    }

    /**
     * MQTT 原始报文
     *
     * @param topic   主题
     * @param payload 报文字节
     * @param tx      true=平台发出(TX),false=平台收到(RX)
     */
    public static void mqtt(String topic, byte[] payload, boolean tx) {
        if (!RAW.isInfoEnabled()) {
            return;
        }
        RAW.info("MQTT {} {} payload={}", tx ? "TX->" : "<-RX", topic, text(payload));
    }

    /**
     * 设备会话事件(连接/断开等,无报文体)
     */
    public static void session(String event, String detail) {
        if (!RAW.isInfoEnabled()) {
            return;
        }
        RAW.info("SESSION {} {}", event, detail);
    }

    /**
     * 字节转十六进制(空格分隔,超长截断)
     */
    public static String hex(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return "(empty)";
        }
        int maxBytes = MAX_TEXT / 3;
        int n = Math.min(bytes.length, maxBytes);
        StringBuilder sb = new StringBuilder(n * 3 + 16);
        for (int i = 0; i < n; i++) {
            if (i > 0) {
                sb.append(' ');
            }
            sb.append(String.format("%02X", bytes[i]));
        }
        if (bytes.length > n) {
            sb.append(" ...(").append(bytes.length).append(" bytes total)");
        }
        return sb.toString();
    }

    /**
     * 字节转文本(UTF-8,超长截断,控制台友好)
     */
    public static String text(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return "(empty)";
        }
        String s = new String(bytes, StandardCharsets.UTF_8);
        return s.length() > MAX_TEXT ? s.substring(0, MAX_TEXT) + "...(" + s.length() + " chars total)" : s;
    }
}
