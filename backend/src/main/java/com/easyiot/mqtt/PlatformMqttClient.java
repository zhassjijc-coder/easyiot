package com.easyiot.mqtt;

import com.easyiot.common.RawProtocolLogger;
import com.easyiot.service.IngestService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 平台内嵌 MQTT 客户端:
 * 1. 订阅 iot/device/+/data,解析上报 payload {sn,timestamp,data:{...}} 交给 IngestService
 * 2. 提供 publish(topic, payload) 供命令下发使用
 */
@Slf4j
@Component
public class PlatformMqttClient {

    public static final String DATA_TOPIC_FILTER = "iot/device/+/data";

    private final EmbeddedMqttBroker broker;
    private final IngestService ingestService;
    private final ObjectMapper objectMapper;

    @Value("${iot.mqtt.client-id:easy-iot-platform}")
    private String clientId;

    private MqttClient client;

    public PlatformMqttClient(EmbeddedMqttBroker broker, IngestService ingestService,
                              ObjectMapper objectMapper) {
        this.broker = broker;
        this.ingestService = ingestService;
        this.objectMapper = objectMapper;
    }

    /**
     * 应用就绪后连接内嵌 Broker 并订阅数据上报主题
     */
    @Async
    @EventListener(ApplicationReadyEvent.class)
    public void connectAndSubscribe() {
        String brokerUrl = "tcp://127.0.0.1:" + broker.getPort();
        int maxRetry = 30;
        for (int i = 1; i <= maxRetry; i++) {
            try {
                client = new MqttClient(brokerUrl, clientId, new MemoryPersistence());
                MqttConnectOptions options = new MqttConnectOptions();
                options.setCleanSession(true);
                options.setAutomaticReconnect(true);
                options.setConnectionTimeout(5);
                client.connect(options);
                client.subscribe(DATA_TOPIC_FILTER, 1, (topic, message) -> handleDataMessage(topic, message));
                log.info("platform mqtt client connected to {} and subscribed {}", brokerUrl, DATA_TOPIC_FILTER);
                return;
            } catch (Exception e) {
                log.warn("connect to embedded broker failed (attempt {}/{}): {}",
                        i, maxRetry, e.getMessage());
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
        log.error("platform mqtt client could not connect after {} attempts", maxRetry);
    }

    /**
     * 发布 JSON 消息到指定主题
     */
    public void publish(String topic, Map<String, Object> payload) {
        try {
            byte[] bytes = objectMapper.writeValueAsBytes(payload);
            MqttMessage message = new MqttMessage(bytes);
            message.setQos(1);
            client.publish(topic, message);
            RawProtocolLogger.mqtt(topic, bytes, true);
        } catch (Exception e) {
            log.error("mqtt publish to {} failed: {}", topic, e.getMessage());
            throw new IllegalStateException("MQTT publish failed: " + e.getMessage(), e);
        }
    }

    private void handleDataMessage(String topic, MqttMessage message) {
        try {
            RawProtocolLogger.mqtt(topic, message.getPayload(), false);
            String sn = extractSn(topic);
            JsonNode payload = objectMapper.readTree(message.getPayload());
            String payloadSn = payload.path("sn").asText(null);
            long ts = payload.path("timestamp").asLong(System.currentTimeMillis());
            Map<String, Object> data = objectMapper.convertValue(
                    payload.path("data"), new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {
                    });
            ingestService.ingest(payloadSn != null ? payloadSn : sn, ts, data);
        } catch (Exception e) {
            log.warn("handle mqtt data failed, topic={}: {}", topic, e.getMessage());
        }
    }

    /**
     * iot/device/{sn}/data -> sn
     */
    static String extractSn(String topic) {
        String[] parts = topic.split("/");
        if (parts.length >= 4) {
            return parts[2];
        }
        return null;
    }
}
