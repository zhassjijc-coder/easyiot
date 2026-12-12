package com.easyiot.runtime;

import lombok.Getter;
import lombok.Setter;

import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Collections;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledFuture;

/**
 * 单个网关的运行时状态(内存):
 * 运行状态 / 最近错误 / 轮询与收发计数 / 各通道最新值。
 */
public class GatewayRuntime {

    /** 通道运行信息(页面展示最新值) */
    @Getter
    public static class ChannelState {
        private final Long channelId;
        @Getter
        private volatile String name;
        @Getter
        private volatile String deviceSn;
        /** propertyKey -> 最新值 */
        @Getter
        private volatile Map<String, Object> lastValue = Map.of();
        @Getter
        private volatile long lastIngestAt;

        ChannelState(Long channelId, String name, String deviceSn) {
            this.channelId = channelId;
            this.name = name;
            this.deviceSn = deviceSn;
        }

        synchronized void record(Map<String, Object> values, long ts) {
            Map<String, Object> snapshot = new LinkedHashMap<>(this.lastValue);
            snapshot.putAll(values);
            this.lastValue = Collections.unmodifiableMap(snapshot);
            this.lastIngestAt = ts;
        }
    }

    @Getter
    private final Long gatewayId;

    /** STOPPED / RUNNING / ERROR */
    @Getter
    private volatile String status = "STOPPED";

    @Getter
    private volatile String lastError;

    /** 最近一次采集/收到数据时间(毫秒) */
    @Getter
    private volatile Long lastPollAt;

    @Getter
    private volatile long successCount;

    @Getter
    private volatile long failCount;

    /** 连续失败次数(达到阈值判定离线/ERROR) */
    @Getter
    private volatile int consecutiveFails;

    /** channelId -> 通道状态 */
    @Getter
    private final Map<Long, ChannelState> channels = new ConcurrentHashMap<>();

    /** Modbus 轮询任务句柄 */
    @Setter
    private volatile ScheduledFuture<?> pollTask;

    @Getter
    @Setter
    private volatile ModbusGatewayTask modbusTask;

    /** MQTT 客户端句柄(由 MqttGatewayTask 管理) */
    @Setter
    @Getter
    private volatile MqttGatewayTask mqttTask;

    @Setter
    private volatile Future<?> mqttConnectTask;

    public GatewayRuntime(Long gatewayId) {
        this.gatewayId = gatewayId;
    }

    /** 同步通道列表(通道增删改后调用) */
    public void syncChannels(Map<Long, String[]> channelInfos) {
        channels.keySet().removeIf(id -> !channelInfos.containsKey(id));
        channelInfos.forEach((id, info) -> channels.compute(id, (key, state) -> {
            if (state == null || !Objects.equals(state.deviceSn, info[1])) {
                return new ChannelState(id, info[0], info[1]);
            }
            state.name = info[0];
            return state;
        }));
    }

    public void recordValues(Long channelId, Map<String, Object> values, long ts) {
        ChannelState state = channels.get(channelId);
        if (state != null) {
            state.record(values, ts);
        }
    }

    public synchronized void markRunning() {
        this.status = "RUNNING";
        this.lastError = null;
        this.consecutiveFails = 0;
    }

    /** 直接写入状态(启动连接中等场景) */
    public synchronized void setStatus(String status) {
        this.status = status;
    }

    public synchronized void setLastError(String lastError) {
        this.lastError = lastError;
    }

    public synchronized boolean markSuccess(long ts) {
        if ("STOPPED".equals(status)) return false;
        this.lastPollAt = ts;
        this.successCount++;
        this.consecutiveFails = 0;
        if (!"RUNNING".equals(status)) {
            status = "RUNNING";
            lastError = null;
            return true; // 状态发生变化
        }
        return false;
    }

    /** 返回 true 表示本次达到失败阈值(触发离线 + ERROR) */
    public synchronized boolean markFailure(int threshold) {
        if ("STOPPED".equals(status)) return false;
        this.failCount++;
        this.consecutiveFails++;
        return consecutiveFails == threshold;
    }

    public synchronized boolean markError(String error) {
        this.status = "ERROR";
        this.lastError = error;
        return true;
    }

    public synchronized void markStopped() {
        this.status = "STOPPED";
        this.lastError = null;
        this.consecutiveFails = 0;
    }

    public void cancelPollTask() {
        if (modbusTask != null) modbusTask.stop();
        this.modbusTask = null;
        ScheduledFuture<?> task = this.pollTask;
        if (task != null) {
            task.cancel(false);
            this.pollTask = null;
        }
    }

    public void shutdownMqtt() {
        Future<?> connecting = this.mqttConnectTask;
        this.mqttConnectTask = null;
        if (connecting != null) connecting.cancel(true);
        MqttGatewayTask task = this.mqttTask;
        this.mqttTask = null;
        if (task != null) {
            task.shutdown();
        }
    }

    public boolean hasTask() { return pollTask != null || mqttTask != null; }
}
