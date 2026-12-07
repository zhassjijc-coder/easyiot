package com.easyiot.video;

import com.easyiot.common.BizException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.*;

class VideoClientTest {
    private HttpServer server;
    private VideoProperties config;
    private VideoClient client;
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicReference<String> channels = new AtomicReference<>("{\"items\":[],\"total\":0}");
    private String play;
    private String answer = "{\"code\":0,\"sdp\":\"v=0\\r\\nm=video 9 UDP/TLS/RTP/SAVPF 96\\r\\n\"}";
    private int status = 200;
    private String query;
    private String auth;
    private String signalingAuth;

    @BeforeEach void setup() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        config = new VideoProperties(); config.setEnabled(true); config.setApiSecret("server_only_secret");
        config.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        play = "{\"items\":[{\"webrtc\":\"webrtc://127.0.0.1:" + server.getAddress().getPort() + "/proxy/sms/index/api/webrtc?token=play_secret\"}]}";
        server.createContext("/", exchange -> {
            calls.incrementAndGet();
            String body;
            if (exchange.getRequestURI().getPath().equals("/channels")) {
                query = exchange.getRequestURI().getRawQuery();
                auth = exchange.getRequestHeaders().getFirst("Authorization"); body = channels.get();
            } else if (exchange.getRequestURI().getPath().endsWith("/play")) body = play;
            else { signalingAuth = exchange.getRequestHeaders().getFirst("Authorization"); body = answer; }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes); exchange.close();
        });
        server.start(); client = new VideoClient(config, new ObjectMapper());
    }
    @AfterEach void teardown() { server.stop(0); }
    @Test void disabledDoesNotCallNetwork() {
        config.setEnabled(false);
        assertThatThrownBy(() -> client.channels(1, 10, null)).isInstanceOf(BizException.class).hasMessageContaining("未启用");
        assertThat(calls.get()).isZero();
    }
    @Test void sanitizedChannelPageUsesBearerAndEncodedSearch() throws Exception {
        channels.set("{\"items\":[{\"id\":\"rtsp_a\",\"name\":\"入口\",\"type\":\"RTSP\",\"is_online\":true,\"config\":{\"source_url\":\"rtsp://user:camera_secret@camera\"}}],\"total\":32}");
        var result = client.channels(3, 12, "入口 &x=1");
        assertThat(query).isEqualTo("page=3&size=12&key=%E5%85%A5%E5%8F%A3%20%26x%3D1");
        assertThat(auth).isEqualTo("Bearer server_only_secret");
        assertThat(result.getTotal()).isEqualTo(32);
        assertThat(result.getRecords().get(0).online()).isTrue();
        assertThat(new ObjectMapper().writeValueAsString(result)).doesNotContain("camera_secret", "source_url", "config");
    }
    @Test void invalidPaginationAndConfigAreRejectedLocally() {
        assertThatThrownBy(() -> client.channels(0, 10, null)).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> client.channels(1, 101, null)).isInstanceOf(BizException.class);
        config.setBaseUrl("http://user:secret@127.0.0.1:15123/api");
        assertThatThrownBy(() -> client.channels(1, 10, null)).hasMessageContaining("配置");
        assertThat(calls.get()).isZero();
    }
    @Test void authenticationFailureIsSanitizedAndDoesNotBecomeUser401() {
        status = 401; channels.set("server_only_secret internal details");
        assertThatThrownBy(() -> client.channels(1, 10, null)).isInstanceOfSatisfying(BizException.class,
                e -> { assertThat(e.getCode()).isEqualTo(502); assertThat(e.getMessage()).doesNotContain("server_only_secret"); });
    }
    @Test void incompatibleOrInvalidResponseFailsClearly() {
        channels.set("{\"data\":[]}");
        assertThatThrownBy(() -> client.channels(1, 10, null)).hasMessageContaining("格式不兼容");
        channels.set("<html>error</html>");
        assertThatThrownBy(() -> client.channels(1, 10, null)).hasMessageContaining("有效 JSON");
    }
    @Test void jsonAndRawSdpAnswersWorkWithoutForwardingApiSecret() {
        assertThat(client.answer("rtsp_a", "v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\n")).startsWith("v=0");
        assertThat(signalingAuth).isNull();
        answer = "v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\n";
        assertThat(client.answer("rtsp_a", answer)).isEqualTo(answer);
    }
    @Test void maliciousMediaUrlsAndRedirectsAreRejected() {
        URI root = URI.create(config.getBaseUrl());
        for (String value : new String[]{"http://example.com/proxy/sms/index/api/webrtc?x=1", config.getBaseUrl()+"/admin?x=1", "file:///etc/passwd", config.getBaseUrl()+"/proxy/sms/index/api/webrtc?x=1#fragment"}) {
            assertThatThrownBy(() -> VideoClient.signalingUri(root, value)).isInstanceOf(BizException.class);
        }
        status = 302;
        assertThatThrownBy(() -> client.channels(1, 10, null)).hasMessageContaining("请求失败");
        assertThat(calls.get()).isEqualTo(1);
    }
    @Test void sdpAndChannelPathInputsAreValidated() {
        assertThatThrownBy(() -> client.answer("camera", "x".repeat(70000))).hasMessageContaining("SDP");
        assertThatThrownBy(() -> client.channel("..")).isInstanceOf(BizException.class);
        assertThat(calls.get()).isZero();
    }
    @Test void missingChannelAndFailedSignalingAreNotSuccessfulPlayback() {
        assertThatThrownBy(() -> client.channel("rtsp_missing")).hasMessageContaining("通道不存在");
        answer = "{\"code\":-1,\"msg\":\"secret-internal-error\"}";
        assertThatThrownBy(() -> client.answer("rtsp_a", "v=0\r\nm=video 9 RTP/AVP 96\r\n"))
                .hasMessageContaining("协商失败").hasMessageNotContaining("secret-internal-error");
    }
}
