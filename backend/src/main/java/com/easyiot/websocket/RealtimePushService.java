package com.easyiot.websocket;

import com.easyiot.entity.AlarmRecord;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * 实时消息推送服务: telemetry / status / alarm
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RealtimePushService {

    private final RealtimeWebSocketHandler handler;
    private final ObjectMapper objectMapper;

    public void pushTelemetry(Long deviceId, String sn, Object values, long ts) {
        broadcast(Map.of("type", "telemetry", "deviceId", deviceId, "sn", sn, "values", values, "ts", ts));
    }

    public void pushStatus(Long deviceId, String sn, String status, long ts) {
        broadcast(Map.of("type", "status", "deviceId", deviceId, "sn", sn, "status", status, "ts", ts));
    }

    public void pushAlarm(AlarmRecord alarm) {
        broadcast(Map.of("type", "alarm", "alarm", alarm, "ts", System.currentTimeMillis()));
    }

    private void broadcast(Object payload) {
        try {
            handler.broadcast(objectMapper.writeValueAsString(payload));
        } catch (Exception e) {
            log.warn("push message failed: {}", e.getMessage());
        }
    }
}
