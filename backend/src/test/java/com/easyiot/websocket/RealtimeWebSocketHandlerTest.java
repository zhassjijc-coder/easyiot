package com.easyiot.websocket;

import com.easyiot.auth.JwtUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.easyiot.auth.LoginUser;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.*;
import java.net.URI;
import java.io.IOException;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RealtimeWebSocketHandlerTest {
    private final JwtUtil jwt = mock(JwtUtil.class);
    private final RealtimeWebSocketHandler handler = new RealtimeWebSocketHandler(jwt, new ObjectMapper());

    private WebSocketSession session(String id, String uri) {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn(id);
        when(session.getUri()).thenReturn(URI.create(uri));
        when(session.isOpen()).thenReturn(true);
        return session;
    }

    @Test
    void unauthenticatedSessionsAreNeverBroadcastTo() throws Exception {
        WebSocketSession missing = session("missing", "ws://localhost/ws/realtime");
        handler.afterConnectionEstablished(missing);
        handler.broadcast("{}");
        verify(missing).close(CloseStatus.POLICY_VIOLATION);
        verify(missing, never()).sendMessage(any());
    }

    @Test
    void invalidTokensAreRejected() throws Exception {
        when(jwt.authenticate("bad")).thenThrow(new IllegalArgumentException("invalid token"));
        WebSocketSession invalid = session("invalid", "ws://localhost/ws/realtime?token=bad");
        handler.afterConnectionEstablished(invalid);
        verify(invalid).close(CloseStatus.NOT_ACCEPTABLE);
    }

    @Test
    void sendFailureClosesAndRemovesTheSession() throws Exception {
        when(jwt.authenticate("valid")).thenReturn(new LoginUser(1L, "test", "USER"));
        WebSocketSession session = session("test", "ws://localhost/ws/realtime?token=valid");
        doThrow(new IOException("broken connection")).when(session).sendMessage(any());
        handler.afterConnectionEstablished(session);
        handler.broadcast("{}"); handler.broadcast("{}");
        verify(session, times(1)).sendMessage(any());
        verify(session).close(CloseStatus.SERVER_ERROR);
    }

    @Test
    void heartbeatsAndTelemetryNeverSendConcurrentlyOnTheSameSession() throws Exception {
        when(jwt.authenticate("valid")).thenReturn(new LoginUser(1L, "test", "USER"));
        WebSocketSession session = session("test", "ws://localhost/ws/realtime?token=valid");
        CountDownLatch sending = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean busy = new AtomicBoolean();
        AtomicBoolean concurrent = new AtomicBoolean();
        doAnswer(invocation -> {
            if (!busy.compareAndSet(false, true)) concurrent.set(true);
            sending.countDown();
            if (!release.await(3, TimeUnit.SECONDS)) throw new AssertionError("send timed out");
            busy.set(false);
            return null;
        }).when(session).sendMessage(any());
        handler.afterConnectionEstablished(session);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> broadcast = executor.submit(() -> handler.broadcast("{\"type\":\"telemetry\"}"));
            assertThat(sending.await(3, TimeUnit.SECONDS)).isTrue();
            handler.handleTextMessage(session, new TextMessage("{\"type\":\"ping\"}"));
            release.countDown();
            broadcast.get(3, TimeUnit.SECONDS);
            assertThat(concurrent).isFalse();
            verify(session, times(2)).sendMessage(any());
        } finally {
            release.countDown(); executor.shutdownNow();
        }
    }
}
