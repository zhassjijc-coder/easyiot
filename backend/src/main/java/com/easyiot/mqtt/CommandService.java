package com.easyiot.mqtt;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.UUID;

/**
 * 命令下发服务: 通过内嵌 MQTT 客户端发布到 iot/device/{sn}/command
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CommandService {

    public static final String COMMAND_TOPIC_PREFIX = "iot/device/";
    public static final String COMMAND_TOPIC_SUFFIX = "/command";

    private final PlatformMqttClient platformMqttClient;

    /**
     * 下发命令,返回 messageId
     */
    public String sendCommand(String sn, String command, Map<String, Object> params) {
        String messageId = UUID.randomUUID().toString().replace("-", "");
        Map<String, Object> payload = Map.of(
                "messageId", messageId,
                "command", command,
                "params", params == null ? Map.of() : params,
                "timestamp", System.currentTimeMillis());
        String topic = COMMAND_TOPIC_PREFIX + sn + COMMAND_TOPIC_SUFFIX;
        platformMqttClient.publish(topic, payload);
        log.info("command sent: topic={}, command={}, messageId={}", topic, command, messageId);
        return messageId;
    }
}
