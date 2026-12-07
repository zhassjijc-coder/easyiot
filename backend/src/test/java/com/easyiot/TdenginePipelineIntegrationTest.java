package com.easyiot;

import com.easyiot.entity.Device;
import com.easyiot.service.DeviceService;
import com.easyiot.service.IngestService;
import com.easyiot.state.StateStore;
import com.easyiot.telemetry.TdengineClient;
import com.easyiot.telemetry.TelemetryOutboxWorker;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.*;

/** Real Spring/MySQL/TDengine pipeline; the HTTP proxy only injects temporary transport failure. */
@EnabledIfSystemProperty(named = "iot.tdengine.pipeline", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "iot.demo-data.enabled=true", "iot.telemetry.store=tdengine", "iot.simulator.enabled=false", "iot.video.enabled=false",
        "iot.telemetry.outbox.poll-interval-ms=3600000", "spring.datasource.hikari.maximum-pool-size=4"
})
class TdenginePipelineIntegrationTest {
    private static final String SUFFIX = Long.toString(System.currentTimeMillis());
    private static final String MYSQL = "easyiot_test_td_" + SUFFIX;
    private static final String TIMESERIES = "easyiot_ts_test_pipeline_" + SUFFIX;
    private static final int MQTT_PORT = freePort();
    private static final AtomicBoolean UNAVAILABLE = new AtomicBoolean();
    private static HttpServer proxy;
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired IngestService ingest;
    @Autowired DeviceService devices;
    @Autowired StateStore state;
    @Autowired TelemetryOutboxWorker worker;
    @Autowired TdengineClient tdengine;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired ObjectMapper json;

    @DynamicPropertySource
    static void configuration(DynamicPropertyRegistry properties) throws Exception {
        Files.createDirectories(Path.of(".cache"));
        Files.writeString(Path.of(".cache/test-databases.txt"), MYSQL + System.lineSeparator(),
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        Files.writeString(Path.of(".cache/tdengine-pipeline-databases.txt"), MYSQL + " " + TIMESERIES + System.lineSeparator(),
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        String target = System.getenv().getOrDefault("IOT_TDENGINE_URL", "http://127.0.0.1:6041");
        HttpClient forward = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        proxy = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        proxy.createContext("/rest/sql", exchange -> {
            try {
                byte[] body;
                int status;
                if (UNAVAILABLE.get()) {
                    status = 503;
                    body = "temporary test outage".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                } else {
                    var request = HttpRequest.newBuilder(URI.create(target + "/rest/sql"))
                            .timeout(Duration.ofSeconds(10))
                            .header("Authorization", exchange.getRequestHeaders().getFirst("Authorization"))
                            .header("Content-Type", "text/plain; charset=utf-8")
                            .POST(HttpRequest.BodyPublishers.ofByteArray(exchange.getRequestBody().readAllBytes())).build();
                    var result = forward.send(request, HttpResponse.BodyHandlers.ofByteArray());
                    status = result.statusCode(); body = result.body();
                }
                exchange.sendResponseHeaders(status, body.length);
                exchange.getResponseBody().write(body);
            } catch (Exception failure) {
                exchange.sendResponseHeaders(502, -1);
            } finally { exchange.close(); }
        });
        proxy.start();
        properties.add("spring.datasource.url", () -> "jdbc:mysql://127.0.0.1:3306/" + MYSQL
                + "?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true");
        properties.add("spring.datasource.username", () -> System.getenv().getOrDefault("MYSQL_USERNAME", "root"));
        properties.add("spring.datasource.password", () -> System.getenv().getOrDefault("MYSQL_PASSWORD", "root"));
        properties.add("iot.telemetry.tdengine.url", () -> "http://127.0.0.1:" + proxy.getAddress().getPort());
        properties.add("iot.telemetry.tdengine.database", () -> TIMESERIES);
        properties.add("iot.mqtt.port", () -> MQTT_PORT);
        properties.add("iot.mqtt.data-path", () -> Path.of(".cache/mqtt", MYSQL).toAbsolutePath().toString());
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) { return socket.getLocalPort(); }
        catch (Exception failure) { throw new IllegalStateException(failure); }
    }

    @AfterAll static void closeProxy() {
        if (proxy != null) proxy.stop(0);
        // Isolated databases are retained and recorded for diagnosis, never drop a user database.
    }

    @Test void committedOutboxRecoversWithoutLosingOrResurrectingHistory() throws Exception {
        Device device = new Device();
        device.setName("TDengine pipeline test");
        device.setSn("TD-PIPELINE-" + SUFFIX);
        device.setProductId(jdbc.queryForObject("SELECT MIN(id) FROM iot_product", Long.class));
        device = devices.create(device);
        long id = device.getId(), timestamp = System.currentTimeMillis();
        String sn = device.getSn();

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            ingest.ingest(sn, timestamp, Map.of("temperature", 10.0));
            status.setRollbackOnly();
        });
        assertThat(pending(id)).isZero();
        assertThat(state.getValues(id)).isEmpty();
        assertThat(tdengine.query(id, null, timestamp - 1, timestamp + 1)).isEmpty();

        UNAVAILABLE.set(true);
        try {
            ingest.ingest(sn, timestamp, Map.of("temperature", 20.0, "状态", "运行😀 ' \\ \n"));
            assertThat(pending(id)).isEqualTo(1);
            assertThat(state.getValues(id)).containsEntry("temperature", 20.0);
            worker.deliver();
            assertThat(pending(id)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT attempts FROM iot_telemetry_outbox WHERE device_id=?", Integer.class, id)).isEqualTo(1);
            ingest.ingest(sn, timestamp, Map.of("temperature", 21.0));
            assertThat(pending(id)).isEqualTo(2);
            assertThatThrownBy(() -> devices.delete(id)).isInstanceOf(IllegalStateException.class);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM iot_device WHERE id=?", Long.class, id)).isEqualTo(1);
            assertThat(pending(id)).isEqualTo(2);
        } finally { UNAVAILABLE.set(false); }

        jdbc.update("UPDATE iot_telemetry_outbox SET next_attempt_at=0 WHERE device_id=?", id);
        worker.deliver();
        assertThat(pending(id)).isZero();
        var rows = devices.telemetry(id, null, timestamp - 1, timestamp + 1);
        assertThat(rows).hasSize(2);
        assertThat(rows).anySatisfy(row -> {
            assertThat(row.getPropertyKey()).isEqualTo("temperature");
            assertThat(row.getValue()).isEqualTo(21.0);
        });
        assertThat(rows).anySatisfy(row -> {
            assertThat(row.getPropertyKey()).isEqualTo("状态");
            assertThat(row.getValueStr()).isEqualTo("运行😀 ' \\ \n");
        });
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM iot_telemetry WHERE device_id=?", Long.class, id)).isZero();
        assertThat(tdengine.count(timestamp - 1, timestamp + 1)).isEqualTo(2);

        var http = HttpClient.newHttpClient();
        var login = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/auth/login"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"username\":\"admin\",\"password\":\"admin123\"}")).build();
        var authenticated = json.readTree(http.send(login, HttpResponse.BodyHandlers.ofString()).body());
        String token = authenticated.path("data").path("token").asText();
        assertThat(token).isNotBlank();
        var status = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/system/telemetry-storage"))
                .header("Authorization", "Bearer " + token).GET().build();
        var storage = json.readTree(http.send(status, HttpResponse.BodyHandlers.ofString()).body());
        assertThat(storage.path("code").asInt()).isEqualTo(200);
        assertThat(storage.path("data").path("store").asText()).isEqualTo("tdengine");

        ingest.ingest(sn, timestamp + 1, Map.of("temperature", 22.0));
        assertThat(pending(id)).isEqualTo(1);
        devices.delete(id);
        assertThat(pending(id)).isZero();
        worker.deliver();
        assertThat(tdengine.query(id, null, timestamp - 1, timestamp + 2)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM iot_device WHERE id=?", Long.class, id)).isZero();
        assertThat(state.getValues(id)).isEmpty();
    }

    private long pending(long deviceId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM iot_telemetry_outbox WHERE device_id=?", Long.class, deviceId);
    }
}
