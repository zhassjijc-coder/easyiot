package com.easyiot.runtime;

import com.easyiot.common.RawProtocolLogger;
import com.easyiot.entity.IotChannel;
import com.easyiot.entity.IotGateway;
import com.easyiot.service.IngestService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MQTT 网关任务:用 Paho 客户端连接网关 config 指定的任意外部 Broker
 * (也含指向本平台内嵌 Broker),订阅 subscribeTopics,按通道自定义点位
 * 的 path 提取 payload 字段后交给 {@link IngestService#ingest}。
 * 未定义 points 的通道把 payload.data 整体透传(与内嵌链路旧行为一致)。
 *
 * 特殊保护:Broker 指向本平台内嵌 Broker 时,与平台内置订阅(iot/device/+/data)重复的主题
 * 自动跳过并打日志说明(避免与 PlatformMqttClient 重复消费造成数据双写);
 * 其余主题(如 demo/+/data)正常订阅。若全部主题重复则不建立客户端。
 */
@Slf4j
public class MqttGatewayTask {

    /** 命令下发主题前缀/后缀(与内嵌链路一致) */
    public static final String COMMAND_TOPIC_PREFIX = "iot/device/";
    public static final String COMMAND_TOPIC_SUFFIX = "/command";

    private final IotGateway gateway;
    private final ObjectMapper objectMapper;
    private final IngestService ingestService;
    private final GatewayRuntimeManager manager;

    @Getter
    private volatile MqttClient client;
    private volatile boolean stopped;

    public MqttGatewayTask(IotGateway gateway, ObjectMapper objectMapper,
                           IngestService ingestService, GatewayRuntimeManager manager) {
        this.gateway = gateway;
        this.objectMapper = objectMapper;
        this.ingestService = ingestService;
        this.manager = manager;
    }

    public static String brokerHost(IotGateway gateway) {
        JsonNode config = gateway.getConfig();
        return config != null && config.hasNonNull("brokerHost")
                ? config.get("brokerHost").asText("127.0.0.1") : "127.0.0.1";
    }

    public static int brokerPort(IotGateway gateway) {
        JsonNode config = gateway.getConfig();
        if (config != null && config.hasNonNull("brokerPort") && config.get("brokerPort").canConvertToInt()) {
            int port = config.get("brokerPort").asInt();
            if (port > 0) {
                return port;
            }
        }
        return 1883;
    }

    public static String username(IotGateway gateway) {
        JsonNode config = gateway.getConfig();
        return config != null && config.hasNonNull("username") ? config.get("username").asText("") : "";
    }

    public static String password(IotGateway gateway) {
        JsonNode config = gateway.getConfig();
        return config != null && config.hasNonNull("password") ? config.get("password").asText("") : "";
    }

    public static String clientId(IotGateway gateway) {
        JsonNode config = gateway.getConfig();
        String cid = config != null && config.hasNonNull("clientId") ? config.get("clientId").asText("") : "";
        // 默认 clientId 带随机后缀:避免重启/重建任务后新旧客户端同 ID 抢占会话造成重连风暴
        return cid.isBlank() ? "easy-iot-gw-" + gateway.getId() + "-"
                + Long.toHexString(System.nanoTime() & 0xFFFF) : cid;
    }

    @SuppressWarnings("unchecked")
    public static List<String> subscribeTopics(IotGateway gateway) {
        JsonNode config = gateway.getConfig();
        List<String> topics = new ArrayList<>();
        if (config != null && config.hasNonNull("subscribeTopics") && config.get("subscribeTopics").isArray()) {
            for (JsonNode t : config.get("subscribeTopics")) {
                String topic = t.asText("").trim();
                if (!topic.isEmpty()) {
                    topics.add(topic);
                }
            }
        }
        return topics;
    }

    public static int qos(IotGateway gateway) {
        JsonNode config = gateway.getConfig();
        if (config != null && config.hasNonNull("qos") && config.get("qos").canConvertToInt()) {
            return Math.min(2, Math.max(0, config.get("qos").asInt()));
        }
        return 1;
    }

    /**
     * 判断网关 Broker 是否指向本平台内嵌 Broker(主机为本机回环且端口与内嵌一致)
     */
    public boolean targetsEmbeddedBroker(int embeddedPort) {
        String host = brokerHost(gateway);
        boolean loopback = "127.0.0.1".equals(host) || "localhost".equals(host) || "0.0.0.0".equals(host);
        return loopback && brokerPort(gateway) == embeddedPort;
    }

    /**
     * 指向内嵌 Broker 时,与平台内置订阅(iot/device/+/data)重叠的主题需跳过,
     * 否则会与 PlatformMqttClient 重复消费造成数据双写;其余主题(如 demo/+/data)正常订阅。
     */
    private static boolean overlapsBuiltinSubscription(String topic) {
        return "iot/device/+/data".equals(topic) || "iot/device/#".equals(topic)
                || "iot/device/+/data/#".equals(topic);
    }

    /**
     * 实际应订阅的主题(剔除与平台内置链路重复的)
     */
    public List<String> effectiveSubscribeTopics() {
        List<String> result = new ArrayList<>();
        for (String topic : subscribeTopics(gateway)) {
            if (!skipped.contains(topic)) {
                result.add(topic);
            }
        }
        return result;
    }

    private volatile boolean selfTargeted = false;
    private final java.util.Set<String> skipped = new java.util.HashSet<>();

    /**
     * 由 manager 调用:标记该网关是否指向内嵌 Broker,并计算需要跳过的重复主题
     */
    public void markSelfTargeted(int embeddedPort) {
        this.selfTargeted = targetsEmbeddedBroker(embeddedPort);
        this.skipped.clear();
        if (this.selfTargeted) {
            for (String topic : subscribeTopics(gateway)) {
                if (overlapsBuiltinSubscription(topic)) {
                    this.skipped.add(topic);
                }
            }
        }
    }

    /**
     * 指向内嵌 Broker 且存在被跳过主题时,供日志说明
     */
    public java.util.Set<String> skippedTopics() {
        return skipped;
    }

    /**
     * 连接 Broker 并订阅(带重试);连接失败抛异常由 manager 标记 ERROR
     */
    public void connectAndSubscribe() throws Exception {
        String brokerUrl = "tcp://" + brokerHost(gateway) + ":" + brokerPort(gateway);
        String cid = clientId(gateway);
        int maxRetry = 3;
        Exception last = null;
        for (int i = 1; i <= maxRetry; i++) {
            if (stopped || Thread.currentThread().isInterrupted()) throw new InterruptedException("MQTT 网关任务已停止");
            MqttClient mqtt = null;
            try {
                mqtt = createClient(brokerUrl, cid);
                synchronized (this) {
                    if (stopped) throw new InterruptedException("MQTT 网关任务已停止");
                    this.client = mqtt; // publish early so shutdown can also close a connection still in progress
                }
                MqttConnectOptions options = new MqttConnectOptions();
                options.setCleanSession(true);
                options.setAutomaticReconnect(true);
                options.setConnectionTimeout(5);
                if (!username(gateway).isBlank()) {
                    options.setUserName(username(gateway));
                }
                if (!password(gateway).isBlank()) {
                    options.setPassword(password(gateway).toCharArray());
                }
                mqtt.connect(options);
                if (stopped) throw new InterruptedException("MQTT 网关任务已停止");
                int qosLevel = qos(gateway);
                List<String> topics = effectiveSubscribeTopics();
                for (String topic : topics) {
                    mqtt.subscribe(topic, qosLevel, (t, message) -> handleDataMessage(t, message));
                }
                if (!skipped.isEmpty()) {
                    log.info("mqtt gateway {} skip subscribing {} on embedded broker "
                            + "(already consumed by platform built-in link, avoid duplicate ingest)",
                            gateway.getId(), skipped);
                }
                log.info("mqtt gateway {} connected to {} as {} and subscribed {}", gateway.getId(), brokerUrl, cid,
                        topics);
                return;
            } catch (Exception e) {
                closeClient(mqtt);
                synchronized (this) { if (this.client == mqtt) this.client = null; }
                if (stopped || Thread.currentThread().isInterrupted() || e instanceof InterruptedException) throw e;
                last = e;
                log.warn("mqtt gateway {} connect attempt {}/{} failed: {}",
                        gateway.getId(), i, maxRetry, e.getMessage());
                if (i == maxRetry) break;
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw ie;
                }
            }
        }
        throw last != null ? last : new IllegalStateException("mqtt gateway connect failed");
    }

    public void shutdown() {
        MqttClient mqtt;
        synchronized (this) { stopped = true; mqtt = this.client; this.client = null; }
        closeClient(mqtt);
    }

    protected MqttClient createClient(String brokerUrl, String clientId) throws MqttException {
        return new MqttClient(brokerUrl, clientId, new MemoryPersistence());
    }

    private void closeClient(MqttClient mqtt) {
        if (mqtt == null) return;
        try { mqtt.disconnectForcibly(500); } catch (Exception ignored) { }
        try { mqtt.close(true); } catch (Exception ignored) { }
    }

    /**
     * 发布命令到该网关 Broker:iot/device/{sn}/command。
     * 运行中直接复用客户端;未运行时临时建连发布后关闭。
     */
    public String publishCommand(String sn, String command, Map<String, Object> params) throws Exception {
        String messageId = java.util.UUID.randomUUID().toString().replace("-", "");
        Map<String, Object> payload = Map.of(
                "messageId", messageId,
                "command", command,
                "params", params == null ? Map.of() : params,
                "timestamp", System.currentTimeMillis());
        String topic = COMMAND_TOPIC_PREFIX + sn + COMMAND_TOPIC_SUFFIX;
        byte[] bytes = objectMapper.writeValueAsBytes(payload);
        MqttClient mqtt = this.client;
        if (mqtt != null && mqtt.isConnected()) {
            mqtt.publish(topic, new MqttMessage(bytes));
            RawProtocolLogger.mqtt(topic, bytes, true);
            log.info("gateway command sent: topic={}, command={}, messageId={}", topic, command, messageId);
            return messageId;
        }
        // 未运行:临时连接发布
        String brokerUrl = "tcp://" + brokerHost(gateway) + ":" + brokerPort(gateway);
        MqttClient temp = new MqttClient(brokerUrl,
                "easy-iot-gwcmd-" + gateway.getId() + "-" + java.util.UUID.randomUUID(),
                new MemoryPersistence());
        try {
            MqttConnectOptions options = new MqttConnectOptions();
            options.setCleanSession(true);
            options.setConnectionTimeout(5);
            if (!username(gateway).isBlank()) {
                options.setUserName(username(gateway));
            }
            if (!password(gateway).isBlank()) {
                options.setPassword(password(gateway).toCharArray());
            }
            temp.connect(options);
            temp.publish(topic, new MqttMessage(bytes));
            RawProtocolLogger.mqtt(topic, bytes, true);
            log.info("gateway command sent (temp connection): topic={}, command={}, messageId={}",
                    topic, command, messageId);
        } finally {
            closeClient(temp);
        }
        return messageId;
    }

    /**
     * 收到上报消息:解析 SN(topic 分段或 payload.sn),匹配通道后按点位提取/透传
     */
    void handleDataMessage(String topic, MqttMessage message) {
        if (stopped) return;
        long ts = System.currentTimeMillis();
        try {
            RawProtocolLogger.mqtt(topic, message.getPayload(), false);
            JsonNode payload = objectMapper.readTree(message.getPayload());
            String payloadSn = payload.hasNonNull("sn") ? payload.get("sn").asText() : null;
            List<IotChannel> channels = manager.channelsOf(gateway.getId());
            boolean handled = false;
            for (IotChannel channel : channels) {
                String sn = matchSn(channel.getDeviceSn(), topic, payloadSn);
                if (sn == null) {
                    continue;
                }
                handled = true;
                JsonNode points = channel.getPoints();
                Map<String, Object> values;
                long dataTs = payload.hasNonNull("timestamp") ? payload.get("timestamp").asLong() : ts;
                if (points != null && points.isArray() && !points.isEmpty()) {
                    // 自定义点位:path 点分路径提取
                    values = new LinkedHashMap<>();
                    for (JsonNode point : points) {
                        String propertyKey = point.hasNonNull("propertyKey") ? point.get("propertyKey").asText() : null;
                        String path = point.hasNonNull("path") ? point.get("path").asText() : null;
                        if (propertyKey == null || propertyKey.isBlank() || path == null || path.isBlank()) {
                            continue;
                        }
                        JsonNode raw = atPath(payload, path);
                        if (raw == null || raw.isMissingNode() || raw.isNull()) {
                            continue;
                        }
                        values.put(propertyKey, convert(raw, point.hasNonNull("dataType")
                                ? point.get("dataType").asText("STRING") : "STRING"));
                    }
                } else {
                    // 未定义点位:payload.data 整体透传(旧行为)
                    values = objectMapper.convertValue(payload.path("data"),
                            new TypeReference<Map<String, Object>>() {
                            });
                    if (values == null) {
                        values = Map.of();
                    }
                }
                if (!values.isEmpty()) {
                    manager.ingestChannelValues(gateway.getId(), this, channel, values, dataTs);
                }
            }
            if (handled) {
                manager.onPollSuccess(gateway.getId(), this, ts);
            } else {
                log.debug("mqtt gateway {} message on topic {} matched no channel", gateway.getId(), topic);
            }
        } catch (Exception e) {
            log.warn("mqtt gateway {} handle message failed, topic={}: {}", gateway.getId(), topic, e.getMessage());
        }
    }

    /**
     * SN 匹配:优先 payload.sn,其次 topic 中出现与通道 deviceSn 相同的分段
     */
    private String matchSn(String deviceSn, String topic, String payloadSn) {
        if (payloadSn != null && !payloadSn.isBlank()) {
            // A declared identity is authoritative; falling back per channel could route
            // one packet to both the payload device and a different topic device.
            return payloadSn.equals(deviceSn) ? deviceSn : null;
        }
        for (String part : topic.split("/")) {
            if (part.equals(deviceSn)) {
                return deviceSn;
            }
        }
        return null;
    }

    /**
     * 点分路径取 JSON 字段:data.temperature → payload.data.temperature
     */
    static JsonNode atPath(JsonNode payload, String path) {
        JsonNode current = payload;
        for (String seg : path.split("\\.")) {
            if (current == null) {
                return null;
            }
            current = current.path(seg);
        }
        return current;
    }

    private Object convert(JsonNode raw, String dataType) {
        return switch (dataType.toUpperCase()) {
            case "NUMBER" -> raw.isNumber() ? raw.doubleValue() : Double.parseDouble(raw.asText());
            case "BOOLEAN" -> raw.isBoolean() ? raw.booleanValue() : Boolean.parseBoolean(raw.asText());
            default -> raw.asText(); // STRING / ENUM
        };
    }
}
