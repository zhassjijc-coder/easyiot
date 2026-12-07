package com.easyiot.websocket;

import com.easyiot.auth.JwtUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.easyiot.auth.LoginUser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 实时推送 WebSocket 处理器 /ws/realtime?token=jwt
 * 连接建立时校验 token,失败直接关闭;成功后加入广播列表
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RealtimeWebSocketHandler extends TextWebSocketHandler {

    private record Connection(Long userId, WebSocketSession session) {}

    private final Map<String, Connection> sessions = new ConcurrentHashMap<>();

    private final JwtUtil jwtUtil;
    private final ObjectMapper objectMapper;

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        try {
            String token = extractToken(session);
            if (token == null) {
                session.close(CloseStatus.POLICY_VIOLATION);
                return;
            }
            LoginUser user = jwtUtil.authenticate(token);
            sessions.put(session.getId(), new Connection(user.getId(),
                    new ConcurrentWebSocketSessionDecorator(session, 10000, 512 * 1024)));
            // Recheck after registration so a concurrent reset or deletion cannot miss this connection.
            jwtUtil.authenticate(token);
            log.info("websocket connected: user={}, sessionId={}", user.getUsername(), session.getId());
        } catch (Exception e) {
            sessions.remove(session.getId());
            log.warn("websocket auth failed: {}", e.getMessage());
            session.close(CloseStatus.NOT_ACCEPTABLE);
            return;
        }
    }

    public void disconnectUser(Long userId) {
        sessions.forEach((id, connection) -> {
            if (userId.equals(connection.userId()) && sessions.remove(id, connection)) {
                try {
                    connection.session().close(CloseStatus.POLICY_VIOLATION);
                } catch (Exception e) {
                    log.debug("websocket close failed for session {}", id, e);
                }
            }
        });
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        try {
            JsonNode node = objectMapper.readTree(message.getPayload());
            if ("ping".equals(node.path("type").asText())) {
                Connection sender = sessions.get(session.getId());
                if (sender != null && sender.session().isOpen()) {
                    sender.session().sendMessage(new TextMessage("{\"type\":\"pong\"}"));
                }
            }
        } catch (Exception e) {
            log.debug("bad websocket message: {}", message.getPayload());
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.remove(session.getId());
        log.info("websocket closed: sessionId={}, status={}", session.getId(), status);
    }

    /**
     * 向所有在线连接广播文本(JSON)
     */
    public void broadcast(String json) {
        TextMessage message = new TextMessage(json);
        for (Connection connection : sessions.values()) {
            WebSocketSession session = connection.session();
            if (!session.isOpen()) {
                sessions.remove(session.getId(), connection);
                continue;
            }
            try {
                session.sendMessage(message);
            } catch (Exception e) {
                log.debug("broadcast to session {} failed: {}", session.getId(), e.getMessage());
                sessions.remove(session.getId(), connection);
                try {
                    session.close(CloseStatus.SERVER_ERROR);
                } catch (Exception ignored) {
                    // 连接已移除,关闭失败不影响其他会话。
                }
            }
        }
    }

    private String extractToken(WebSocketSession session) {
        if (session.getUri() == null) {
            return null;
        }
        String query = session.getUri().getQuery();
        if (query == null) {
            return null;
        }
        for (String pair : query.split("&")) {
            int idx = pair.indexOf('=');
            if (idx > 0 && "token".equals(pair.substring(0, idx))) {
                return URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }
}
