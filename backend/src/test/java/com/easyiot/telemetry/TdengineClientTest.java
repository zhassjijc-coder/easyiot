package com.easyiot.telemetry;

import com.easyiot.entity.Telemetry;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.*;

/** Local REST protocol fixtures; this suite does not claim to run a real TDengine server. */
class TdengineClientTest {
    private HttpServer server;
    private TdengineProperties properties;
    private TdengineClient client;
    private final List<String> sql = new ArrayList<>();
    private final AtomicReference<String> response = new AtomicReference<>("{\"code\":0,\"data\":[[0]],\"rows\":1}");
    private int httpCode;
    private String authorization;
    private long responseDelayMs;
    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/rest/sql", exchange -> {
            sql.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            authorization = exchange.getRequestHeaders().getFirst("Authorization");
            byte[] body = response.get().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(httpCode == 0 ? 200 : httpCode, body.length);
            try {
                if (responseDelayMs > 0) {
                    exchange.getResponseBody().write(body, 0, 1); exchange.getResponseBody().flush();
                    Thread.sleep(responseDelayMs);
                    exchange.getResponseBody().write(body, 1, body.length - 1);
                } else exchange.getResponseBody().write(body);
            } catch (java.io.IOException ignored) { }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            exchange.close();
        }); server.start();
        properties = new TdengineProperties();
        properties.setUrl("http://127.0.0.1:" + server.getAddress().getPort());
        client = new TdengineClient(properties, new ObjectMapper());
    }
    @AfterEach void stop() { server.stop(0); }
    static Telemetry row(long device, String key, Double number, String text, long ts) {
        Telemetry row = new Telemetry(); row.setDeviceId(device); row.setPropertyKey(key);
        row.setValue(number); row.setValueStr(text); row.setTs(ts); return row;
    }
    @Test void writesUtf8TextAndEscapesSqlDelimitersWithoutPuttingKeysInIdentifiers() {
        String key = "温度😀'; DROP DATABASE x;--\\";
        client.write(List.of(row(17, key, null, "O'Brien\"\\目录\n\r\t", 1700000000123L)));
        assertThat(sql).hasSize(1);
        assertThat(sql.get(0)).contains("t_" + TdengineClient.childTable(17, key).substring(2), "1700000000123,NULL",
                "温度😀\\'; DROP DATABASE x;--\\\\", "O\\'Brien\\\"\\\\目录\\n\\r\\t");
        assertThat(authorization).isEqualTo("Basic " + Base64.getEncoder().encodeToString("root:taosdata".getBytes(StandardCharsets.UTF_8)));
        assertThat(TdengineClient.childTable(17, key)).matches("t_[a-f0-9]{64}");
        assertThat(TdengineClient.childTable(17, key)).isNotEqualTo(TdengineClient.childTable(18, key));
    }
    @Test void mapsMillisecondNumbersNumericAndTextValuesAndBoundsTheQuery() {
        response.set("{\"code\":0,\"data\":[[1700000000123,17,\"temperature\",23.5,null],[1700000000124,17,\"状态\",null,\"开😀\"]]}");
        var result = client.query(17, "状态'\\", 100, 200);
        assertThat(result).hasSize(2);
        assertThat(result.get(0).getTs()).isEqualTo(1700000000123L);
        assertThat(result.get(0).getValue()).isEqualTo(23.5);
        assertThat(result.get(0).getValueStr()).isNull();
        assertThat(result.get(1).getValue()).isNull();
        assertThat(result.get(1).getValueStr()).isEqualTo("开😀");
        assertThat(sql.get(0)).contains("CAST(`ts` AS BIGINT)", "`ts` >= 100 AND `ts` <= 200",
                "`property_key`='状态\\'\\\\'", "ORDER BY `ts` ASC, `property_key` ASC LIMIT 10001");
    }
    @Test void rejectsBothHttpFailuresAndSqlErrorsEvenWhenHttpStatusIs200() {
        httpCode = 401;
        assertThatThrownBy(() -> client.count(0, 10)).hasMessageContaining("HTTP 401");
        httpCode = 0; response.set("{\"code\":9728,\"desc\":\"secret source SQL\"}");
        assertThatThrownBy(() -> client.count(0, 10)).hasMessageContaining("9728").hasMessageNotContaining("secret");
    }
    @Test void rejectsMalformedSuccessAndUnexpectedResultShapes() {
        response.set("{\"data\":[[1]]}");
        assertThatThrownBy(() -> client.count(0, 10)).hasMessageContaining("failed");
        response.set("{\"code\":0,\"data\":[[\"not-a-timestamp\",17,\"t\",1,null]]}");
        assertThatThrownBy(() -> client.query(17, null, 0, 10)).hasMessageContaining("Malformed");
    }
    @Test void initializationRequiresMillisecondDatabaseAndNeverSilentlyChangesExistingPrecision() {
        response.set("{\"code\":0,\"data\":[[\"us\"]]}");
        assertThatThrownBy(client::initialize).hasMessageContaining("ms precision");
        assertThat(sql).hasSize(2);
        assertThat(sql.get(0)).contains("PRECISION 'ms' KEEP 365", "VGROUPS 1 BUFFER 16");
        assertThat(sql.get(1)).contains("`precision`");
    }
    @Test void initializationRejectsAnExistingIncompatibleStableBeforeAcceptingTelemetry() {
        response.set("{\"code\":0,\"data\":[[\"ms\",\"365d,365d,365d\"]]}");
        assertThatThrownBy(client::initialize).hasMessageContaining("stable schema does not match");
        assertThat(sql).hasSize(4);
        assertThat(sql.get(3)).isEqualTo("DESCRIBE `easyiot_ts`.`telemetry`");
    }
    @Test void initializationRejectsShorterActualRetentionAndUnknownMetadataBeforeAnyBatchCanBeAccepted() {
        response.set("{\"code\":0,\"data\":[[\"ms\",\"7d,7d,7d\"]]}");
        assertThatThrownBy(client::initialize).hasMessageContaining("actual KEEP").hasMessageContaining("IOT_TDENGINE_KEEP_DAYS");
        assertThat(sql).hasSize(2);
        response.set("{\"code\":0,\"data\":[[\"ms\",\"not-retention\"]]}");
        assertThatThrownBy(client::initialize).hasMessageContaining("Cannot parse actual TDengine KEEP");
    }
    @Test void refusesInvalidIdentifiersCredentialsInUrlAndOutOfRangeTelemetryBeforeSending() {
        properties.setDatabase("x;DROP DATABASE x");
        assertThatThrownBy(() -> new TdengineClient(properties, new ObjectMapper())).isInstanceOf(IllegalArgumentException.class);
        properties.setDatabase("easyiot_ts"); properties.setUrl("http://root:password@localhost:6041/path");
        assertThatThrownBy(() -> new TdengineClient(properties, new ObjectMapper())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.write(List.of(row(1, "x".repeat(65), 1d, null, 10)))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.write(List.of(row(1, "t", null, "x".repeat(256), 10)))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.write(List.of(row(1, "t", Double.NaN, null, 10)))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.write(List.of(row(1, "t", null, "\0", 10)))).isInstanceOf(IllegalArgumentException.class);
        assertThat(sql).isEmpty();
    }
    @Test void deletionDropsOnlyVerifiedChildIdentifiersIncludingEmptyTables() {
        response.set("{\"code\":0,\"data\":[[\"t_" + "a".repeat(64) + "\"]]}");
        client.deleteDevice(17);
        assertThat(sql.get(0)).contains("SELECT DISTINCT TBNAME", "`device_id`=17");
        assertThat(sql.get(1)).isEqualTo("DROP TABLE IF EXISTS `easyiot_ts`.`t_" + "a".repeat(64) + "`");
        response.set("{\"code\":0,\"data\":[[\"x`; DROP DATABASE system\"]]}");
        assertThatThrownBy(() -> client.deleteDevice(17)).hasMessageContaining("Unexpected");
    }
    @Test void oversizedRestResponsesAreCancelledBeforeTheyCanFillTheHeap() {
        response.set("{\"code\":0,\"data\":[[\"" + "x".repeat(8 * 1024 * 1024) + "\"]]}");
        assertThatThrownBy(() -> client.count(0, 10)).hasMessageContaining("unavailable")
                .hasRootCauseMessage("TDengine REST response exceeds 8 MiB; narrow query range");
    }
    @Test void theDeadlineAlsoAppliesToServersWhichStallAfterSendingResponseHeaders() {
        properties.setTimeoutMs(100);
        client = new TdengineClient(properties, new ObjectMapper());
        responseDelayMs = 500;
        long before = System.nanoTime();
        assertThatThrownBy(() -> client.count(0, 10)).hasMessageMatching("TDengine REST (timeout|unavailable)");
        assertThat(java.time.Duration.ofNanos(System.nanoTime() - before).toMillis()).isLessThan(1500);
    }
}
