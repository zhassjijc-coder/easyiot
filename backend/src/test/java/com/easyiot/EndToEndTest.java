package com.easyiot;

import com.easyiot.support.ModbusTestServer;
import com.easyiot.service.IngestService;
import com.easyiot.state.StateStore;
import com.fasterxml.jackson.databind.*;
import org.eclipse.paho.client.mqttv3.*;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import static org.assertj.core.api.Assertions.*;

/** 显式启用的真实 MySQL/HTTP/MQTT/WebSocket/Modbus 集成测试。 */
@EnabledIfSystemProperty(named = "iot.integration", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"iot.demo-data.enabled=true", "iot.telemetry.store=mysql", "iot.simulator.enabled=false", "iot.video.enabled=false", "spring.datasource.hikari.maximum-pool-size=4"})
class EndToEndTest {
    private static final String DATABASE = "easyiot_test_" + System.currentTimeMillis();
    private static final int MQTT_PORT = freePort();
    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired IngestService ingest;
    @Autowired StateStore state;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private String admin;

    @Test void reverseModbusGatewayPollsWritesAndMarksDisconnect() throws Exception {
        admin = login("admin", "admin123");
        long product = api("POST", "/products", Map.of("name", "Reverse", "code", "REVERSE", "protocol", "MODBUS_TCP_SERVER")).path("id").asLong();
        long device = api("POST", "/devices", Map.of("name", "Reverse meter", "sn", "RT-1", "productId", product)).path("id").asLong();
        var settings = Map.of("name", "Reverse gateway", "protocol", "MODBUS_TCP_SERVER",
                "config", Map.of("heartbeat", "47 57 30 31", "heartbeatFormat", "HEX", "pollIntervalMs", 500, "unitId", 7));
        long id = api("POST", "/gateways", settings).path("id").asLong();
        String path = "/gateways/" + id;
        try {
            for (var heartbeat : List.of("GW01", "GW", "GW0123", "")) {
                request("POST", "/gateways", Map.of("name", "Conflict", "protocol", "MODBUS_TCP_SERVER",
                        "config", Map.of("heartbeat", heartbeat)), admin, 400);
            }
            JsonNode info = api("GET", path + "/runtime", null).path("runtimeInfo");
            assertThat(info.path("connected").asBoolean()).isFalse();
            var command = Map.of("command", "setProperty", "params", Map.of("temperature", 55));
            try (Socket peer = new Socket("127.0.0.1", info.path("listenPort").asInt())) {
                peer.setSoTimeout(5000);
                peer.getOutputStream().write("GW01".getBytes(StandardCharsets.US_ASCII));
                api("POST", path + "/channels", Map.of("name", "Reverse channel", "deviceSn", "RT-1",
                        "points", List.of(Map.of("propertyKey", "temperature", "functionCode", 3, "registerAddress", 42, "modbusDataType", "UINT16"))));
                byte[] poll = peer.getInputStream().readNBytes(12);
                assertThat(poll[6]).isEqualTo((byte) 7);
                assertThat(poll[7]).isEqualTo((byte) 3);
                peer.getOutputStream().write(ModbusTestServer.normalReply(poll));
                await(() -> jdbc.queryForObject("SELECT COUNT(*) FROM iot_telemetry WHERE device_id=? AND value=42", Integer.class, device) > 0);
                var snapshot = api("GET", path + "/runtime", null).path("runtimeInfo");
                assertThat(api("GET", path, null).path("connection").path("connected").asBoolean()).isTrue();
                assertThat(api("POST", path + "/start", null).path("connection").path("remotePort").asInt()).isEqualTo(peer.getLocalPort());
                assertThat(snapshot.path("remoteIp").asText()).isEqualTo("127.0.0.1");
                assertThat(snapshot.path("remotePort").asInt()).isEqualTo(peer.getLocalPort());
                assertThat(snapshot.path("lastHeartbeatAt").asLong()).isPositive();
                var result = CompletableFuture.supplyAsync(() -> {
                    try { return api("POST", "/devices/" + device + "/commands", command); }
                    catch (Exception e) { throw new CompletionException(e); }
                });
                for (int i = 0; i < 6; i++) {
                    byte[] req = peer.getInputStream().readNBytes(12);
                    peer.getOutputStream().write(ModbusTestServer.normalReply(req));
                    if (req[7] == 6) {
                        assertThat(ModbusTestServer.word(req, 10)).isEqualTo(55);
                        break;
                    }
                }
                assertThat(result.get(5, TimeUnit.SECONDS).path("messageId").asText()).isNotBlank();
            }
            await(() -> "OFFLINE".equals(jdbc.queryForObject("SELECT status FROM iot_device WHERE id=?", String.class, device)));
            request("POST", "/devices/" + device + "/commands", command, admin, 400);
            assertThat(api("PUT", path, Map.of("enabled", false)).path("status").asText()).isEqualTo("STOPPED");
            var restarted = api("PUT", path, Map.of("enabled", true));
            assertThat(restarted.path("status").asText()).isEqualTo("RUNNING");
            try (Socket second = new Socket("127.0.0.1", restarted.path("connection").path("listenPort").asInt())) {
                second.setSoTimeout(5000);
                second.getOutputStream().write("GW01".getBytes(StandardCharsets.US_ASCII));
                assertThat(second.getInputStream().readNBytes(12)).hasSize(12);
                api("POST", path + "/stop", null);
                assertThat(second.getInputStream().read()).isEqualTo(-1);
            }
        } finally {
            api("DELETE", path, null);
            api("DELETE", "/devices/" + device, null);
            api("DELETE", "/products/" + product, null);
        }
    }

    @Test void optionalVideoIsDisabledWithoutExternalService() throws Exception {
        String token = login("admin", "admin123");
        assertThat(request("GET", "/features", null, token, 200).path("video").asBoolean()).isFalse();
        request("GET", "/video/bindings", null, token, 404);
        request("GET", "/video/channels", null, token, 404);
    }

    @Test
    void schemaCanBeAppliedRepeatedlyWithoutSuppressingSqlFailures() throws Exception {
        long usersBefore = jdbc.queryForObject("SELECT COUNT(*) FROM sys_user", Long.class);
        long productsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM iot_product", Long.class);
        try (var connection = Objects.requireNonNull(jdbc.getDataSource()).getConnection()) {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/schema.sql"));
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/schema.sql"));
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sys_user", Long.class)).isEqualTo(usersBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM iot_product", Long.class)).isEqualTo(productsBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() "
                + "AND table_name = 'iot_device' AND column_name IN ('modbus_host','modbus_port','unit_id','poll_interval_ms')", Integer.class))
                .isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() "
                + "AND table_name = 'iot_cloud_scene'", Integer.class)).isEqualTo(1);
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        try {
            Files.createDirectories(Path.of(".cache"));
            Files.writeString(Path.of(".cache", "test-database.txt"), DATABASE);
            Files.writeString(Path.of(".cache", "test-databases.txt"), DATABASE + System.lineSeparator(), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (java.io.IOException e) { throw new IllegalStateException("Cannot record test database", e); }
        registry.add("spring.datasource.url", () -> "jdbc:mysql://127.0.0.1:3306/" + DATABASE
                + "?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true");
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("MYSQL_USERNAME", "root"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("MYSQL_PASSWORD", "root"));
        registry.add("iot.modbus-server.port", () -> 0);
        registry.add("iot.mqtt.port", () -> MQTT_PORT);
        registry.add("iot.mqtt.data-path", () -> Path.of(".cache", "mqtt", DATABASE).toAbsolutePath().toString());
    }

    static int freePort() {
        try (var socket = new java.net.ServerSocket(0)) { return socket.getLocalPort(); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    JsonNode request(String method, String path, Object body, String token, int code) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api" + path))
                .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json");
        if (token != null) builder.header("Authorization", "Bearer " + token);
        builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        JsonNode result = json.readTree(response.body());
        assertThat(result.path("code").asInt()).as(method + " " + path + ": " + response.body()).isEqualTo(code);
        return result.path("data");
    }

    JsonNode api(String method, String path, Object body) throws Exception {
        return request(method, path, body, admin, 200);
    }

    String login(String username, String password) throws Exception {
        return request("POST", "/auth/login", Map.of("username", username, "password", password), null, 200).path("token").asText();
    }

    void await(BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) throw new AssertionError("integration condition timed out");
            Thread.sleep(100);
        }
    }

    static class Messages implements java.net.http.WebSocket.Listener {
        final List<String> messages = new CopyOnWriteArrayList<>();
        final StringBuilder current = new StringBuilder();
        final CompletableFuture<Integer> closed = new CompletableFuture<>();
        @Override public void onOpen(java.net.http.WebSocket ws) { ws.request(1); }
        @Override public CompletionStage<?> onText(java.net.http.WebSocket ws, CharSequence data, boolean last) {
            current.append(data);
            if (last) { messages.add(current.toString()); current.setLength(0); }
            ws.request(1); return null;
        }
        @Override public CompletionStage<?> onClose(java.net.http.WebSocket ws, int status, String reason) {
            closed.complete(status); return null;
        }
        boolean has(String type) { return messages.stream().anyMatch(m -> m.contains("\"type\":\"" + type + "\"")); }
    }

    @Test
    void managementValidationAndExternalMqttGatewayWorkTogether() throws Exception {
        Files.createDirectories(Path.of(".cache"));
        Files.writeString(Path.of(".cache", "test-database.txt"), DATABASE);
        admin = login("admin", "admin123");
        String user = login("user", "user123");
        request("GET", "/devices?page=invalid", null, admin, 400);
        request("POST", "/devices", Map.of("name", "Invalid", "sn", "INVALID", "productId", 999999), admin, 404);
        request("POST", "/products", Map.of("name", "", "code", "INVALID"), admin, 400);
        request("POST", "/alarm-rules", Map.of("name", "Invalid reference", "productId", 999999, "propertyKey", "temperature", "operator", ">", "threshold", 30), admin, 404);

        long productId = api("POST", "/products", Map.of("name", "Managed Product", "code", "MANAGED-CRUD", "protocol", "MQTT")).path("id").asLong();
        api("PUT", "/products/" + productId + "/properties", List.of(
                Map.of("propertyKey", "temperature", "name", "Temperature", "dataType", "NUMBER", "unit", "°C", "min", 0, "max", 100),
                Map.of("propertyKey", "running", "name", "Running", "dataType", "BOOLEAN")));
        request("PUT", "/products/" + productId + "/properties", List.of(
                Map.of("propertyKey", "temperature", "name", "Temperature", "dataType", "NUMBER", "min", 50, "max", 20)), admin, 400);
        assertThat(api("GET", "/products/" + productId, null).path("properties").size()).isEqualTo(2);
        api("PUT", "/products/" + productId, Map.of("name", "Managed Updated", "category", "", "description", ""));
        assertThat(api("GET", "/products?keyword=MANAGED-CRUD", null).path("records").get(0).path("name").asText()).isEqualTo("Managed Updated");

        String sn = "MANAGED-DEVICE";
        long deviceId = api("POST", "/devices", Map.of("name", "Managed Device", "sn", sn, "productId", productId)).path("id").asLong();
        request("DELETE", "/products/" + productId, null, admin, 400);
        request("POST", "/devices/" + deviceId + "/commands", Map.of("params", Map.of()), admin, 400);
        request("POST", "/devices/" + deviceId + "/commands", Map.of("command", "setProperty", "params", Map.of()), admin, 400);
        api("PUT", "/devices/" + deviceId, Map.of("enabled", false));
        assertThat(api("GET", "/devices?keyword=" + sn + "&status=DISABLED", null).path("total").asInt()).isEqualTo(1);
        api("PUT", "/devices/" + deviceId, Map.of("enabled", true));

        long ruleId = api("POST", "/alarm-rules", Map.of("name", "Managed rule", "productId", productId,
                "propertyKey", "temperature", "operator", ">", "threshold", 30, "level", "WARN", "enabled", true)).path("id").asLong();
        api("PUT", "/alarm-rules/" + ruleId, Map.of("name", "Managed updated rule", "threshold", 32));
        request("PUT", "/alarm-rules/" + ruleId, Map.of("operator", "unsupported"), admin, 400);

        Map<String, Object> widget = Map.of("i", "managed-widget", "type", "valueCard", "title", "Temperature",
                "x", 0, "y", 0, "w", 6, "h", 3, "deviceId", deviceId, "propertyKey", "temperature");
        JsonNode dashboard = request("POST", "/dashboards", Map.of("name", "Managed user dashboard", "widgets", List.of(widget), "ownerUserId", 1), user, 200);
        long dashboardId = dashboard.path("id").asLong();
        assertThat(dashboard.path("ownerUserId").asLong()).isEqualTo(2);
        JSONAssert.assertEquals(json.writeValueAsString(List.of(widget)), request("GET", "/dashboards/" + dashboardId, null, user, 200).path("widgets").toString(), JSONCompareMode.STRICT);
        request("PUT", "/dashboards/" + dashboardId, Map.of("widgets", Map.of("bad", true)), user, 400);
        assertThat(api("GET", "/dashboards/" + dashboardId, null).path("widgets").size()).isEqualTo(1);

        long gatewayId = api("POST", "/gateways", Map.of("name", "Managed MQTT", "protocol", "MQTT", "enabled", false,
                "config", Map.of("brokerHost", "127.0.0.1", "brokerPort", MQTT_PORT, "clientId", "it-managed-gateway", "subscribeTopics", List.of("managed/#"), "qos", 1))).path("id").asLong();
        long channelId = api("POST", "/gateways/" + gatewayId + "/channels", Map.of("name", "Managed channel", "deviceSn", sn,
                "points", List.of(Map.of("propertyKey", "temperature", "path", "payload.t", "dataType", "NUMBER")))).path("id").asLong();
        JsonNode channel = api("PUT", "/channels/" + channelId, Map.of("name", "Updated channel",
                "points", List.of(Map.of("propertyKey", "temperature", "path", "payload.temperature", "dataType", "NUMBER"))));
        assertThat(channel.path("points").get(0).path("path").asText()).isEqualTo("payload.temperature");
        request("PUT", "/channels/" + channelId, Map.of("name", ""), admin, 400);
        assertThat(api("GET", "/channels/" + channelId, null).path("name").asText()).isEqualTo("Updated channel");

        Messages messages = new Messages();
        var ws = http.newWebSocketBuilder().buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws/realtime?token=" + admin), messages).get(5, TimeUnit.SECONDS);
        MqttClient publisher = new MqttClient("tcp://127.0.0.1:" + MQTT_PORT, "it-managed-publisher", new MemoryPersistence());
        try {
            publisher.connect();
            api("PUT", "/gateways/" + gatewayId, Map.of("enabled", true));
            api("POST", "/gateways/" + gatewayId + "/start", null);
            await(() -> "RUNNING".equals(jdbc.queryForObject("SELECT status FROM iot_gateway WHERE id=?", String.class, gatewayId)));
            publisher.publish("managed/" + sn + "/reading", json.writeValueAsBytes(Map.of("sn", sn, "payload", Map.of("temperature", 37))), 1, false);
            await(() -> jdbc.queryForObject("SELECT COUNT(*) FROM iot_telemetry WHERE device_id=? AND property_key='temperature' AND value=37", Integer.class, deviceId) > 0);
            assertThat(api("GET", "/devices/" + deviceId + "/realtime", null).path("values").path("temperature").asInt()).isEqualTo(37);
            assertThat(api("GET", "/gateways/" + gatewayId + "/runtime", null).path("runtimeInfo").path("successCount").asLong()).isPositive();
            JsonNode alarms = api("GET", "/alarms?deviceId=" + deviceId + "&status=ACTIVE", null);
            long alarmId = alarms.path("records").get(0).path("id").asLong();
            JsonNode handled = api("PUT", "/alarms/" + alarmId + "/handle", null);
            await(() -> messages.messages.stream().anyMatch(m -> m.contains("\"status\":\"HANDLED\"")));
            assertThat(api("PUT", "/alarms/" + alarmId + "/handle", null).path("handledAt")).isEqualTo(handled.path("handledAt"));
            assertThat(api("GET", "/alarms?deviceId=" + deviceId + "&status=ACTIVE", null).path("total").asInt()).isZero();
            api("POST", "/gateways/" + gatewayId + "/stop", null);
            assertThat(api("GET", "/gateways/" + gatewayId + "/runtime", null).path("status").asText()).isEqualTo("STOPPED");
        } finally {
            if (publisher.isConnected()) publisher.disconnect();
            publisher.close(); ws.abort();
            api("DELETE", "/gateways/" + gatewayId, null);
        }
        request("GET", "/channels/" + channelId, null, admin, 404);
        request("DELETE", "/dashboards/" + dashboardId, null, user, 200);
        api("DELETE", "/alarm-rules/" + ruleId, null);
        api("DELETE", "/devices/" + deviceId, null);
        api("DELETE", "/products/" + productId, null);
    }

    @Test
    void realProtocolsAndApiWorkTogether() throws Exception {
        // 记录随机测试库名称,便于检查;运行完成后仅删除本次创建的库。
        Files.createDirectories(Path.of(".cache"));
        Files.writeString(Path.of(".cache", "test-database.txt"), DATABASE);
        request("GET", "/devices", null, null, 401);
        request("POST", "/auth/login", Map.of("username", "admin", "password", "wrong"), null, 401);
        admin = login("admin", "admin123");
        String user = login("user", "user123");
        assertThat(api("GET", "/auth/me", null).path("role").asText()).isEqualTo("ADMIN");
        api("GET", "/stats/overview", null);
        api("POST", "/gateways/1/stop", null);

        JsonNode product = api("POST", "/products", Map.of("name", "Integration", "code", "IT-PRODUCT", "protocol", "MQTT"));
        long productId = product.path("id").asLong();
        JsonNode properties = api("PUT", "/products/" + productId + "/properties", List.of(
                Map.of("propertyKey", "temperature", "name", "Temperature", "dataType", "NUMBER")));
        assertThat(properties.path("properties").size()).isEqualTo(1);
        String sn = "IT-DEVICE";
        long deviceId = api("POST", "/devices", Map.of("name", "Integration Device", "sn", sn, "productId", productId)).path("id").asLong();
        api("PUT", "/devices/" + deviceId, Map.of("name", "Updated"));
        assertThat(api("GET", "/devices/" + deviceId, null).path("product").path("properties").get(0)
                .path("propertyKey").asText()).isEqualTo("temperature");
        JsonNode devicePage = api("GET", "/devices?keyword=" + sn, null);
        assertThat(devicePage.path("records").get(0).path("product").path("properties").size()).isEqualTo(1);
        long ruleId = api("POST", "/alarm-rules", Map.of("name", "Integration alarm", "productId", productId,
                "propertyKey", "temperature", "operator", ">", "threshold", 28, "level", "CRITICAL", "enabled", true)).path("id").asLong();

        long dashboardId = api("POST", "/dashboards", Map.of("name", "Admin private", "widgets", List.of())).path("id").asLong();
        request("GET", "/dashboards/" + dashboardId, null, user, 403);
        assertThat(request("GET", "/dashboards", null, user, 200).toString()).doesNotContain("Admin private");
        api("PUT", "/dashboards/" + dashboardId, Map.of("name", "Updated dashboard"));

        // 云组态：真实数据库保存文档并检查普通用户隔离。
        Map<String, Object> sceneComponent = new LinkedHashMap<>();
        sceneComponent.putAll(Map.of("id", "metric-1", "type", "metric", "x", 40, "y", 40,
                "width", 240, "height", 160, "title", "Temperature", "deviceId", deviceId,
                "propertyKey", "temperature", "unit", "°C"));
        sceneComponent.put("min", 0); sceneComponent.put("max", 100); sceneComponent.put("precision", 1);
        Map<String, Object> sceneDocument = Map.of("version", 1, "width", 1440, "height", 900,
                "background", "#ffffff", "showGrid", true, "components", List.of(sceneComponent));
        JsonNode scene = api("POST", "/cloud-scenes", Map.of("name", "Admin process scene", "document", sceneDocument));
        long sceneId = scene.path("id").asLong();
        assertThat(scene.has("documentJson")).isFalse();
        JSONAssert.assertEquals(json.writeValueAsString(sceneDocument),
                api("GET", "/cloud-scenes/" + sceneId, null).path("document").toString(), JSONCompareMode.STRICT);
        request("GET", "/cloud-scenes/" + sceneId, null, user, 403);
        request("PUT", "/cloud-scenes/" + sceneId, Map.of("name", "Not allowed"), user, 403);
        request("DELETE", "/cloud-scenes/" + sceneId, null, user, 403);
        assertThat(request("GET", "/cloud-scenes", null, user, 200).toString()).doesNotContain("Admin process scene");
        JsonNode userScene = request("POST", "/cloud-scenes", Map.of("name", "User scene", "ownerUserId", 1), user, 200);
        long userSceneId = userScene.path("id").asLong();
        assertThat(userScene.path("ownerUserId").asLong()).isEqualTo(2);
        assertThat(userScene.path("document").path("components").isArray()).isTrue();
        assertThat(api("GET", "/cloud-scenes/" + userSceneId, null).path("name").asText()).isEqualTo("User scene");
        JsonNode updatedDocument = json.valueToTree(sceneDocument);
        ((com.fasterxml.jackson.databind.node.ObjectNode) updatedDocument).put("background", "#eef5ff");
        api("PUT", "/cloud-scenes/" + sceneId, Map.of("name", "Updated process scene", "document", updatedDocument));
        assertThat(api("GET", "/cloud-scenes/" + sceneId, null).path("document").path("background").asText()).isEqualTo("#eef5ff");
        request("PUT", "/cloud-scenes/" + sceneId, Map.of("document", Map.of("version", 1, "components", List.of())), admin, 400);
        JSONAssert.assertEquals(updatedDocument.toString(),
                api("GET", "/cloud-scenes/" + sceneId, null).path("document").toString(), JSONCompareMode.STRICT);
        request("DELETE", "/cloud-scenes/" + userSceneId, null, user, 200);
        api("DELETE", "/cloud-scenes/" + sceneId, null);
        request("GET", "/cloud-scenes/" + sceneId, null, admin, 404);

        Messages denied = new Messages();
        var invalidWs = http.newWebSocketBuilder().buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws/realtime?token=invalid"), denied).get(5, TimeUnit.SECONDS);
        assertThat(denied.closed.get(5, TimeUnit.SECONDS)).isEqualTo(1003);
        invalidWs.abort();
        Messages messages = new Messages();
        var ws = http.newWebSocketBuilder().buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws/realtime?token=" + admin), messages).get(5, TimeUnit.SECONDS);
        ws.sendText("{\"type\":\"ping\"}", true).get(5, TimeUnit.SECONDS);
        await(() -> messages.has("pong"));
        MqttClient mqtt = new MqttClient("tcp://127.0.0.1:" + MQTT_PORT, sn, new MemoryPersistence());
        try {
            mqtt.connect();
            CompletableFuture<String> command = new CompletableFuture<>();
            mqtt.subscribe("iot/device/" + sn + "/command", (topic, message) -> command.complete(new String(message.getPayload(), StandardCharsets.UTF_8)));
            await(() -> jdbc.queryForObject("SELECT status FROM iot_device WHERE id=?", String.class, deviceId).equals("ONLINE"));
            Map<String, Object> values = new HashMap<>(); values.put("temperature", 35); values.put("humidity", null);
            byte[] payload = json.writeValueAsBytes(Map.of("sn", sn, "timestamp", System.currentTimeMillis(), "data", values));
            mqtt.publish("iot/device/" + sn + "/data", payload, 1, false);
            mqtt.publish("iot/device/" + sn + "/data", payload, 1, false);
            await(() -> jdbc.queryForObject("SELECT COUNT(*) FROM iot_telemetry WHERE device_id=?", Integer.class, deviceId) == 2);
            await(() -> messages.has("telemetry") && messages.has("alarm"));
            assertThat(api("GET", "/devices/" + deviceId + "/realtime", null).path("values").path("temperature").asInt()).isEqualTo(35);
            assertThat(api("GET", "/devices/" + deviceId + "/telemetry?propertyKey=temperature", null).size()).isGreaterThan(0);
            JsonNode alarms = api("GET", "/alarms?deviceId=" + deviceId + "&status=ACTIVE", null);
            assertThat(alarms.path("total").asLong()).isEqualTo(1);
            long rollbackTs = System.currentTimeMillis();
            Map<String, Object> failingValues = new LinkedHashMap<>();
            failingValues.put("temperature", 99); failingValues.put("oversized", "x".repeat(1000));
            assertThatThrownBy(() -> ingest.ingest(sn, rollbackTs, failingValues)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM iot_telemetry WHERE device_id=? AND ts=?", Integer.class, deviceId, rollbackTs)).isZero();
            assertThat(((Number) state.getValues(deviceId).get("temperature")).intValue()).isEqualTo(35);
            api("PUT", "/devices/" + deviceId, Map.of("enabled", false));
            ingest.ingest(sn, rollbackTs, Map.of("temperature", 99));
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM iot_telemetry WHERE device_id=?", Integer.class, deviceId)).isEqualTo(2);
            api("PUT", "/devices/" + deviceId, Map.of("enabled", true));
            JsonNode sent = api("POST", "/devices/" + deviceId + "/commands", Map.of("command", "reboot", "params", Map.of()));
            assertThat(json.readTree(command.get(5, TimeUnit.SECONDS)).path("messageId").asText()).isEqualTo(sent.path("messageId").asText());
            api("PUT", "/alarms/" + alarms.path("records").get(0).path("id").asLong() + "/handle", null);
            mqtt.disconnect();
            await(() -> jdbc.queryForObject("SELECT status FROM iot_device WHERE id=?", String.class, deviceId).equals("OFFLINE"));
            assertThat(messages.has("status")).isTrue();
        } finally {
            if (mqtt.isConnected()) mqtt.disconnect();
            mqtt.close(); ws.abort();
        }

        try (var slave = new ModbusTestServer(ModbusTestServer::normalReply)) {
            long gatewayId = api("POST", "/gateways", Map.of("name", "Integration Modbus", "protocol", "MODBUS_TCP", "enabled", false,
                    "config", Map.of("host", "127.0.0.1", "port", slave.port(), "unitId", 1, "pollIntervalMs", 200))).path("id").asLong();
            api("POST", "/gateways/" + gatewayId + "/channels", Map.of("name", "Integration channel", "deviceSn", sn,
                    "points", List.of(Map.of("propertyKey", "temperature", "functionCode", 3, "registerAddress", 42, "modbusDataType", "UINT16"))));
            request("PUT", "/gateways/" + gatewayId, Map.of("config", Map.of("host", "localhost", "port", 70000)), admin, 400);
            api("PUT", "/gateways/" + gatewayId, Map.of("enabled", true));
            api("POST", "/gateways/" + gatewayId + "/start", null);
            await(() -> jdbc.queryForObject("SELECT COUNT(*) FROM iot_telemetry WHERE device_id=? AND value=42", Integer.class, deviceId) > 0);
            JsonNode runtime = api("GET", "/gateways/" + gatewayId + "/runtime", null);
            assertThat(runtime.path("status").asText()).isEqualTo("RUNNING");
            assertThat(runtime.path("runtimeInfo").path("successCount").asLong()).isGreaterThan(0);
            api("POST", "/devices/" + deviceId + "/commands", Map.of("command", "setProperty", "params", Map.of("temperature", 55)));
            api("POST", "/gateways/" + gatewayId + "/stop", null);
            api("DELETE", "/gateways/" + gatewayId, null);
        }
        api("DELETE", "/dashboards/" + dashboardId, null);
        api("DELETE", "/alarm-rules/" + ruleId, null);
        api("DELETE", "/devices/" + deviceId, null);
        api("DELETE", "/products/" + productId, null);
        api("GET", "/gateways/all", null);
        System.out.println("INTEGRATION DATABASE: " + DATABASE);
    }
}
