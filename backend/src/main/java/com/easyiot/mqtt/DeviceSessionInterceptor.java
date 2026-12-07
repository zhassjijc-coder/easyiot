package com.easyiot.mqtt;

import com.easyiot.service.IngestService;
import io.moquette.interception.AbstractInterceptHandler;
import io.moquette.interception.messages.InterceptConnectMessage;
import io.moquette.interception.messages.InterceptConnectionLostMessage;
import io.moquette.interception.messages.InterceptDisconnectMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Moquette 拦截器: 监听设备 CONNECT / DISCONNECT / 连接丢失事件,
 * 按 username(优先) 或 clientId 识别设备 sn,更新在线状态并推送 WebSocket。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeviceSessionInterceptor extends AbstractInterceptHandler {

    private final IngestService ingestService;

    @Override
    public String getID() {
        return "DeviceSessionInterceptor";
    }

    @Override
    public void onConnect(InterceptConnectMessage msg) {
        String sn = resolveSn(msg.getUsername(), msg.getClientID());
        log.info("mqtt client connected: clientId={}, username={}", msg.getClientID(), msg.getUsername());
        ingestService.deviceOnline(sn);
    }

    @Override
    public void onDisconnect(InterceptDisconnectMessage msg) {
        String sn = resolveSn(msg.getUsername(), msg.getClientID());
        log.info("mqtt client disconnected: clientId={}, username={}", msg.getClientID(), msg.getUsername());
        ingestService.deviceOffline(sn);
    }

    @Override
    public void onConnectionLost(InterceptConnectionLostMessage msg) {
        String sn = resolveSn(msg.getUsername(), msg.getClientID());
        log.info("mqtt client connection lost: clientId={}, username={}", msg.getClientID(), msg.getUsername());
        ingestService.deviceOffline(sn);
    }

    @Override
    public void onSessionLoopError(Throwable throwable) {
        log.warn("mqtt session loop error: {}", throwable.getMessage());
    }

    private String resolveSn(String username, String clientId) {
        if (username != null && !username.isBlank()) {
            return username;
        }
        return clientId;
    }
}
