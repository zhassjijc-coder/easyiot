package com.easyiot.runtime;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.easyiot.entity.IotChannel;
import com.easyiot.entity.IotGateway;
import com.easyiot.mapper.IotChannelMapper;
import com.easyiot.mapper.IotGatewayMapper;
import com.easyiot.mqtt.EmbeddedMqttBroker;
import com.easyiot.modbus.ModbusTcpServer;
import com.easyiot.service.IngestService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * 网关运行时管理器(核心):
 * 每个网关持有一个 {@link GatewayRuntime}。
 * - MODBUS_TCP:start 时按 pollIntervalMs 建立轮询任务({@link ModbusGatewayTask});
 * - MQTT:start 时用 Paho 连接配置的 Broker 并订阅({@link MqttGatewayTask});
 * - 应用启动时自动 start 所有 enabled 网关;stop 释放资源。
 * 连续 ≥3 次采集失败 → 所有通道设备 deviceOffline + 网关 status=ERROR;成功恢复 RUNNING。
 */
@Slf4j
@Component
public class GatewayRuntimeManager {

    /** 连续失败阈值 */
    private static final int FAIL_THRESHOLD = 3;

    private final IotGatewayMapper gatewayMapper;
    private final IotChannelMapper channelMapper;
    private final IngestService ingestService;
    private final ObjectMapper objectMapper;
    private final EmbeddedMqttBroker embeddedMqttBroker;
    private final ModbusTcpServer modbusServer;

    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(4, r -> {
        Thread t = new Thread(r, "gateway-runtime");
        t.setDaemon(true);
        return t;
    });

    /** gatewayId -> runtime */
    private final Map<Long, GatewayRuntime> runtimes = new ConcurrentHashMap<>();

    @Autowired
    public GatewayRuntimeManager(IotGatewayMapper gatewayMapper, IotChannelMapper channelMapper,
                                 IngestService ingestService, ObjectMapper objectMapper,
                                 EmbeddedMqttBroker embeddedMqttBroker, ModbusTcpServer modbusServer) {
        this.modbusServer = modbusServer;
        this.gatewayMapper = gatewayMapper;
        this.channelMapper = channelMapper;
        this.ingestService = ingestService;
        this.objectMapper = objectMapper;
        this.embeddedMqttBroker = embeddedMqttBroker;
    }

    /** 应用启动后自动拉起全部 enabled 网关 */
    @Async
    @EventListener(ApplicationReadyEvent.class)
    public void startAllEnabled() {
        List<IotGateway> gateways = gatewayMapper.selectList(new LambdaQueryWrapper<IotGateway>()
                .eq(IotGateway::getEnabled, true));
        for (IotGateway gateway : gateways) {
            try {
                start(gateway.getId());
            } catch (Exception e) {
                log.error("auto start gateway {} failed: {}", gateway.getId(), e.getMessage());
            }
        }
        log.info("gateway runtime manager started, enabled gateways: {}", gateways.size());
    }

    @PreDestroy
    public void shutdown() {
        for (Long id : new ArrayList<>(runtimes.keySet())) {
            try {
                stop(id);
            } catch (Exception ignored) {
                // 关闭失败无需处理
            }
        }
        scheduler.shutdownNow();
    }

    // ============ 生命周期 ============

    /**
     * 启动操作幂等，重复点击不能中断正在连接的 MQTT 客户端或设备长连接。
     */
    public synchronized void start(Long gatewayId) {
        if (!isRunning(gatewayId)) startOrReplace(gatewayId);
    }

    private void startOrReplace(Long gatewayId) {
        IotGateway gateway = requireGateway(gatewayId);
        if (!Boolean.TRUE.equals(gateway.getEnabled())) return;
        stopInternal(gatewayId, false);
        GatewayRuntime runtime = runtimes.computeIfAbsent(gatewayId, GatewayRuntime::new);
        syncChannelStates(gateway, runtime);
        try {
            if (IotGateway.isModbus(gateway.getProtocol())) {
                long interval = ModbusGatewayTask.pollIntervalMs(gateway);
                ModbusGatewayTask task = new ModbusGatewayTask(gateway, objectMapper, ingestService, this);
                if (IotGateway.SERVER.equals(gateway.getProtocol())) task.listen(modbusServer);
                runtime.setModbusTask(task);
                runtime.markRunning();
                runtime.setPollTask(scheduler.scheduleWithFixedDelay(() -> {
                    try {
                        if (!task.ready()) return;
                        var channels = enabledChannels(gatewayId);
                        if (!channels.isEmpty() && runtime.getModbusTask() == task) task.poll(channels);
                    } catch (Exception e) {
                        log.warn("gateway {} poll error: {}", gatewayId, e.getMessage());
                    }
                }, 0, interval, TimeUnit.MILLISECONDS));
                persistStatus(gatewayId, runtime, "modbus poll task started, interval=" + interval + "ms");
                log.info("gateway {} ({}) started, protocol={}, pollInterval={}ms",
                        gatewayId, gateway.getName(), gateway.getProtocol(), interval);
            } else if ("MQTT".equalsIgnoreCase(gateway.getProtocol())) {
                MqttGatewayTask task = createMqttTask(gateway);
                task.markSelfTargeted(embeddedMqttBroker.getPort());
                runtime.setMqttTask(task);
                if (task.effectiveSubscribeTopics().isEmpty()) {
                    // 指向本平台内嵌 Broker 且主题与平台内置链路重复:跳过订阅,避免数据双写
                    runtime.markRunning();
                    persistStatus(gatewayId, runtime, null);
                    log.info("mqtt gateway {} has no effective subscriptions, skipped builtin topics={}", gatewayId, task.skippedTopics());
                } else {
                    // 连接可能耗时,放到调度线程执行避免阻塞调用方
                    runtime.setStatus("RUNNING"); // connecting; failure is subsequently reported as ERROR
                    runtime.setMqttConnectTask(scheduler.submit(() -> {
                        try {
                            task.connectAndSubscribe();
                            synchronized (runtime) {
                                if (runtime.getMqttTask() != task) return;
                                runtime.markRunning();
                                persistStatus(gatewayId, runtime, null);
                            }
                        } catch (Exception e) {
                            synchronized (runtime) {
                                if (runtime.getMqttTask() != task) return;
                                log.error("mqtt gateway {} connect failed: {}", gatewayId, e.getMessage());
                                runtime.markError(e.getMessage());
                                persistStatus(gatewayId, runtime, null);
                            }
                        }
                    }));
                }
            } else {
                throw new IllegalArgumentException("不支持的网关协议: " + gateway.getProtocol());
            }
        } catch (Exception e) {
            runtime.markError(e.getMessage());
            persistStatus(gatewayId, runtime, null);
            throw e instanceof RuntimeException re ? re : new RuntimeException(e);
        }
    }

    /**
     * 停止网关并释放资源
     */
    public void stop(Long gatewayId) {
        stopInternal(gatewayId, true);
    }

    private synchronized void stopInternal(Long gatewayId, boolean persist) {
        GatewayRuntime runtime = runtimes.get(gatewayId);
        if (runtime != null) {
            synchronized (runtime) {
                boolean reverse = runtime.getModbusTask() != null && runtime.getModbusTask().isReverse();
                runtime.markStopped();
                runtime.cancelPollTask();
                runtime.shutdownMqtt();
                if (reverse) offline(gatewayId);
                if (persist) {
                    persistStatus(gatewayId, runtime, null);
                    log.info("gateway {} stopped", gatewayId);
                }
            }
        }
    }

    /**
     * 配置/通道变更后:若网关正在运行则重启生效
     */
    public synchronized void restartIfRunning(Long gatewayId) {
        GatewayRuntime runtime = runtimes.get(gatewayId);
        boolean running = runtime != null && runtime.hasTask();
        IotGateway gateway = gatewayMapper.selectById(gatewayId);
        if (gateway == null || !Boolean.TRUE.equals(gateway.getEnabled())) {
            if (runtime != null) {
                stopInternal(gatewayId, true);
            }
            return;
        }
        if (running) {
            startOrReplace(gatewayId);
        }
    }

    /** Channel changes are picked up on the next poll without disconnecting the remote DTU. */
    public synchronized void channelsChanged(Long id) {
        GatewayRuntime runtime = runtimes.get(id);
        if (runtime != null && runtime.getModbusTask() != null && runtime.getModbusTask().isReverse()) {
            synchronized (runtime) {
                syncChannelStates(requireGateway(id), runtime);
            }
        } else {
            restartIfRunning(id);
        }
    }

    void disconnected(Long id, ModbusGatewayTask task) {
        scheduler.execute(() -> withCurrentTask(id, task, runtime -> {
            if (!task.ready()) offline(id);
        }));
    }

    private void offline(Long id) {
        for (var channel : enabledChannels(id)) {
            try {
                ingestService.deviceOffline(channel.getDeviceSn());
            } catch (Exception e) {
                log.warn("gateway {} failed to mark channel {} offline", id, channel.getId(), e);
            }
        }
    }

    // ============ 运行状态 ============

    /**
     * 页面运行状态接口数据
     */
    public Map<String, Object> runtimeInfo(Long gatewayId) {
        IotGateway gateway = requireGateway(gatewayId);
        GatewayRuntime runtime = runtimes.get(gatewayId);
        Map<String, Object> result = new LinkedHashMap<>();
        String status = runtime != null ? runtime.getStatus() : safeStatus(gateway);
        result.put("status", status);
        result.put("lastError", runtime != null ? runtime.getLastError() : gateway.getLastError());
        Map<String, Object> info = new LinkedHashMap<>();
        if (runtime != null) {
            info.put("lastPollAt", runtime.getLastPollAt());
            info.put("successCount", runtime.getSuccessCount());
            info.put("failCount", runtime.getFailCount());
            List<Map<String, Object>> channels = new ArrayList<>();
            for (GatewayRuntime.ChannelState state : runtime.getChannels().values()) {
                Map<String, Object> c = new LinkedHashMap<>();
                c.put("id", state.getChannelId());
                c.put("name", state.getName());
                c.put("deviceSn", state.getDeviceSn());
                c.put("lastValue", state.getLastValue());
                channels.add(c);
            }
            info.put("channels", channels);
        } else {
            info.put("lastPollAt", null);
            info.put("successCount", 0);
            info.put("failCount", 0);
            info.put("channels", List.of());
        }
        if (IotGateway.SERVER.equals(gateway.getProtocol())) modbusServer.describe(gateway, info);
        result.put("runtimeInfo", info);
        return result;
    }

    public void describeConnection(IotGateway gateway) {
        if (IotGateway.SERVER.equals(gateway.getProtocol())) {
            Map<String, Object> info = new LinkedHashMap<>();
            modbusServer.describe(gateway, info);
            gateway.setConnection(info);
        }
    }

    public boolean isRunning(Long gatewayId) {
        GatewayRuntime runtime = runtimes.get(gatewayId);
        return runtime != null && "RUNNING".equals(runtime.getStatus());
    }

    // ============ 采集回调(由任务调用) ============

    public void onPollSuccess(Long gatewayId, Object source, long ts) {
        withCurrentTask(gatewayId, source, runtime -> {
        boolean changed = runtime.markSuccess(ts);
        if (changed) {
            log.info("gateway {} recovered to RUNNING", gatewayId);
            persistStatus(gatewayId, runtime, null);
        }
        });
    }

    public void onPollFailure(Long gatewayId, Object source, List<IotChannel> channels, Exception error) {
        withCurrentTask(gatewayId, source, runtime -> {
        boolean thresholdReached = runtime.markFailure(FAIL_THRESHOLD);
        if (thresholdReached) {
            log.warn("gateway {} poll failed {} times: {}", gatewayId, FAIL_THRESHOLD, error.getMessage());
            for (IotChannel channel : channels) {
                try {
                    ingestService.deviceOffline(channel.getDeviceSn());
                } catch (Exception ignored) {
                    // 离线推送失败不影响状态标记
                }
            }
            runtime.markError(error.getMessage());
            persistStatus(gatewayId, runtime, null);
        }
        });
    }

    public void ingestChannelValues(Long gatewayId, Object source, IotChannel channel, Map<String, Object> values, long ts) {
        withCurrentTask(gatewayId, source, runtime -> {
            ingestService.ingest(channel.getDeviceSn(), ts, values);
            runtime.recordValues(channel.getId(), values, ts);
        });
    }

    /** A stopped/replaced task must never write telemetry or change the new task's status. */
    private void withCurrentTask(Long gatewayId, Object source, Consumer<GatewayRuntime> action) {
        GatewayRuntime runtime = runtimes.get(gatewayId);
        if (runtime == null || source == null) return;
        synchronized (runtime) {
            if ("STOPPED".equals(runtime.getStatus())
                    || source != runtime.getModbusTask() && source != runtime.getMqttTask()) return;
            action.accept(runtime);
        }
    }

    /**
     * 网关的启用通道列表(含 points 解析)
     */
    public List<IotChannel> channelsOf(Long gatewayId) {
        return enabledChannels(gatewayId);
    }

    // ============ 内部工具 ============

    private List<IotChannel> enabledChannels(Long gatewayId) {
        List<IotChannel> channels = channelMapper.selectList(new LambdaQueryWrapper<IotChannel>()
                .eq(IotChannel::getGatewayId, gatewayId)
                .eq(IotChannel::getEnabled, true));
        for (IotChannel channel : channels) {
            hydratePoints(channel);
        }
        return channels;
    }

    private void syncChannelStates(IotGateway gateway, GatewayRuntime runtime) {
        Map<Long, String[]> infos = new HashMap<>();
        for (IotChannel channel : channelMapper.selectList(new LambdaQueryWrapper<IotChannel>()
                .eq(IotChannel::getGatewayId, gateway.getId()))) {
            infos.put(channel.getId(), new String[]{channel.getName(), channel.getDeviceSn()});
        }
        runtime.syncChannels(infos);
    }

    private void persistStatus(Long gatewayId, GatewayRuntime runtime, String message) {
        try {
            // updateById skips null fields, which otherwise leaves an old error in the database after recovery.
            gatewayMapper.update(null, new LambdaUpdateWrapper<IotGateway>()
                    .eq(IotGateway::getId, gatewayId).set(IotGateway::getStatus, runtime.getStatus())
                    .set(IotGateway::getLastError, runtime.getLastError()));
        } catch (Exception e) {
            log.warn("persist gateway status failed: gateway={} - {}", gatewayId, e.getMessage());
        }
        if (message != null) {
            log.info("gateway {}: {}", gatewayId, message);
        }
    }

    private String safeStatus(IotGateway gateway) {
        return gateway.getStatus() != null ? gateway.getStatus() : "STOPPED";
    }

    protected MqttGatewayTask createMqttTask(IotGateway gateway) {
        return new MqttGatewayTask(gateway, objectMapper, ingestService, this);
    }

    private IotGateway requireGateway(Long gatewayId) {
        IotGateway gateway = gatewayMapper.selectById(gatewayId);
        if (gateway == null) {
            throw new IllegalArgumentException("网关不存在: " + gatewayId);
        }
        hydrateConfig(gateway);
        return gateway;
    }

    /** JSON 字符串列 → 输出/使用的 JsonNode */
    public void hydrateConfig(IotGateway gateway) {
        if (gateway.getConfig() == null) {
            String json = gateway.getConfigJson();
            try {
                gateway.setConfig(json != null && !json.isBlank() ? objectMapper.readTree(json)
                        : objectMapper.createObjectNode());
            } catch (Exception e) {
                gateway.setConfig(objectMapper.createObjectNode());
            }
        }
    }

    /** JSON 字符串列 → 输出/使用的 JsonNode */
    public void hydratePoints(IotChannel channel) {
        if (channel.getPoints() == null) {
            String json = channel.getPointsJson();
            try {
                channel.setPoints(json != null && !json.isBlank() ? objectMapper.readTree(json)
                        : objectMapper.createArrayNode());
            } catch (Exception e) {
                channel.setPoints(objectMapper.createArrayNode());
            }
        }
    }
}
