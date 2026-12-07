package com.easyiot.video;

import com.fasterxml.jackson.databind.*;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;

/** Real HTTP + MySQL; video platform protocol is a fixture, not a real camera. */
@EnabledIfSystemProperty(named = "iot.integration", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"iot.demo-data.enabled=true", "iot.telemetry.store=mysql", "iot.video.enabled=true", "iot.video.api-secret=fixture_secret", "iot.simulator.enabled=false"})
class VideoIntegrationTest {
    private static final String DATABASE = "easyiot_test_video_" + System.currentTimeMillis();
    private static HttpServer upstream;
    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    private final HttpClient http = HttpClient.newHttpClient();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) throws Exception {
        upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.createContext("/", exchange -> {
            String body = exchange.getRequestURI().getPath().equals("/channels")
                ? "{\"items\":[{\"id\":\"rtsp_fixture\",\"name\":\"测试摄像头\",\"type\":\"RTSP\",\"is_online\":true,\"config\":{\"password\":\"camera_secret\"}}],\"total\":1}"
                : "{\"items\":[{\"webrtc\":\"http://untrusted.invalid/proxy/sms/index/api/webrtc?token=secret\"}]}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8); exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes); exchange.close();
        }); upstream.start();
        Files.createDirectories(Path.of(".cache"));
        Files.writeString(Path.of(".cache/test-databases.txt"), DATABASE + System.lineSeparator(), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        registry.add("iot.video.base-url", () -> "http://127.0.0.1:" + upstream.getAddress().getPort());
        registry.add("spring.datasource.url", () -> "jdbc:mysql://127.0.0.1:3306/" + DATABASE + "?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true");
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("MYSQL_USERNAME", "root"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("MYSQL_PASSWORD", "root"));
        try (var socket = new java.net.ServerSocket(0)) { int mqtt = socket.getLocalPort(); registry.add("iot.mqtt.port", () -> mqtt); }
        registry.add("iot.mqtt.data-path", () -> Path.of(".cache/mqtt", DATABASE).toAbsolutePath().toString());
    }
    @AfterAll static void stop() { if (upstream != null) upstream.stop(0); }
    JsonNode api(String method, String path, Object body, String token, int code) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api" + path)).timeout(Duration.ofSeconds(12)).header("Content-Type", "application/json");
        if (token != null) builder.header("Authorization", "Bearer " + token);
        builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var result = json.readTree(http.send(builder.build(), HttpResponse.BodyHandlers.ofString()).body());
        assertThat(result.path("code").asInt()).as(path + " " + result).isEqualTo(code);
        return result.path("data");
    }
    String login(String username, String password) throws Exception {
        return api("POST", "/auth/login", Map.of("username", username, "password", password), null, 200).path("token").asText();
    }
    @Test void bindingLifecyclePermissionsPersistenceAndDeviceCascade() throws Exception {
        String admin = login("admin", "admin123"), user = login("user", "user123");
        api("GET", "/video/bindings", null, null, 401);
        assertThat(api("GET", "/features", null, admin, 200).path("video").asBoolean()).isTrue();
        assertThat(api("GET", "/video/channels", null, admin, 200).toString()).doesNotContain("camera_secret", "password");
        api("GET", "/video/channels", null, user, 403);
        long device = api("POST", "/devices", Map.of("name", "Video test", "sn", "VIDEO-FIXTURE", "productId", 1), admin, 200).path("id").asLong();
        var binding = Map.of("deviceId", device, "channelId", "rtsp_fixture", "name", "测试监控", "enabled", true);
        api("POST", "/video/bindings", binding, user, 403);
        long id = api("POST", "/video/bindings", binding, admin, 200).path("id").asLong();
        api("POST", "/video/bindings", binding, admin, 400);
        assertThat(jdbc.queryForObject("SELECT name FROM iot_video_binding WHERE id=?", String.class, id)).isEqualTo("测试监控");
        assertThat(api("GET", "/video/bindings?deviceId=" + device, null, user, 200).path("total").asInt()).isEqualTo(1);
        api("PUT", "/video/bindings/" + id, binding, user, 403);
        api("DELETE", "/video/bindings/" + id, null, user, 403);
        api("POST", "/video/bindings/" + id + "/offer", Map.of("sdp", "v=0\r\nm=video 9 RTP/AVP 96\r\n"), user, 502);
        api("PUT", "/video/bindings/" + id, Map.of("deviceId", device, "channelId", "rtsp_fixture", "name", "已停用", "enabled", false), admin, 200);
        api("POST", "/video/bindings/" + id + "/offer", Map.of("sdp", "v=0\r\nm=video 9 RTP/AVP 96\r\n"), user, 400);
        api("DELETE", "/video/bindings/" + id, null, admin, 200);
        api("POST", "/video/bindings", binding, admin, 200);
        api("DELETE", "/devices/" + device, null, admin, 200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM iot_video_binding WHERE device_id=?", Long.class, device)).isZero();
    }
}
