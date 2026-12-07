package com.easyiot.telemetry;

import com.easyiot.entity.Telemetry;
import com.easyiot.common.BizException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

/** TDengine 3.x taosAdapter REST SQL; fully qualified SQL avoids session USE state. */
@Component
@ConditionalOnProperty(name = "iot.telemetry.store", havingValue = "tdengine", matchIfMissing = true)
public class TdengineClient {
    private final TdengineProperties properties;
    private final ObjectMapper json;
    private final HttpClient http;
    private final URI endpoint;
    private final String authorization;
    private final String database;
    public TdengineClient(TdengineProperties properties, ObjectMapper json) {
        this.properties = properties;
        this.json = json;
        if (!properties.getDatabase().matches("[a-z][a-z0-9_]{0,63}"))
            throw new IllegalArgumentException("TDengine database must match [a-z][a-z0-9_]{0,63}");
        if (properties.getTimeoutMs() < 100 || properties.getTimeoutMs() > 60000
                || properties.getKeepDays() < 1 || properties.getKeepDays() > 365000
                || properties.getQueryLimit() < 1 || properties.getQueryLimit() > 100000)
            throw new IllegalArgumentException("Invalid TDengine timeout-ms or keep-days");
        URI base = URI.create(properties.getUrl());
        if (!("http".equals(base.getScheme()) || "https".equals(base.getScheme()))
                || base.getHost() == null || base.getUserInfo() != null || base.getQuery() != null
                || base.getFragment() != null || !(base.getPath().isEmpty() || "/".equals(base.getPath())))
            throw new IllegalArgumentException("TDengine url must be an http(s) origin without credentials/path/query");
        endpoint = base.resolve("/rest/sql");
        database = "`" + properties.getDatabase() + "`";
        authorization = "Basic " + Base64.getEncoder().encodeToString(
                (properties.getUsername() + ":" + properties.getPassword()).getBytes(StandardCharsets.UTF_8));
        http = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(properties.getTimeoutMs())).build();
    }
    @PostConstruct
    public void initialize() {
        execute("CREATE DATABASE IF NOT EXISTS " + database + " PRECISION 'ms' KEEP " + properties.getKeepDays()
                + (properties.getKeepDays() < 10 ? " DURATION 1" : "") + " VGROUPS 1 BUFFER 16");
        // Existing databases must retain millisecond precision; otherwise integer timestamps are ambiguous.
        JsonNode metadata = execute("SELECT `precision`,`keep` FROM information_schema.ins_databases WHERE name="
                + literal(properties.getDatabase()));
        if (metadata.path("data").size() != 1 || !"ms".equals(metadata.path("data").get(0).get(0).asText()))
            throw new IllegalStateException("TDengine database must use ms precision");
        JsonNode keep = metadata.path("data").get(0).path(1);
        if (!keep.isTextual() || retentionMillis(keep.asText()) < properties.getKeepDays() * 86_400_000L)
            throw new IllegalStateException("TDengine actual KEEP is shorter than configured " + properties.getKeepDays()
                    + " days; align IOT_TDENGINE_KEEP_DAYS or ALTER DATABASE before starting");
        execute("CREATE STABLE IF NOT EXISTS " + table() + " (`ts` TIMESTAMP, `value` DOUBLE, `value_str` NCHAR(255))"
                + " TAGS (`device_id` BIGINT, `property_key` NCHAR(64))");
        JsonNode fields = execute("DESCRIBE " + table()).path("data");
        String[] names = {"ts", "value", "value_str", "device_id", "property_key"};
        String[] types = {"TIMESTAMP", "DOUBLE", "NCHAR", "BIGINT", "NCHAR"};
        int[] lengths = {8, 8, 255, 8, 64};
        if (fields.size() != names.length) throw new IllegalStateException("TDengine telemetry stable schema does not match EasyIoT");
        for (int i = 0; i < names.length; i++) {
            JsonNode field = fields.get(i);
            if (field.size() < 4 || !names[i].equals(field.get(0).asText()) || !types[i].equals(field.get(1).asText())
                    || lengths[i] != field.get(2).asInt() || (i >= 3) != "TAG".equals(field.get(3).asText()))
                throw new IllegalStateException("TDengine telemetry stable schema does not match EasyIoT");
        }
    }
    private String table() { return database + ".`telemetry`"; }
    private static long retentionMillis(String keep) {
        long longest = 0;
        for (String part : keep.split(",", -1)) {
            var match = java.util.regex.Pattern.compile("([0-9]+)([dhm]?)", java.util.regex.Pattern.CASE_INSENSITIVE)
                    .matcher(part.trim());
            if (!match.matches()) throw new IllegalStateException("Cannot parse actual TDengine KEEP; database retention must be verified");
            try {
                long multiplier = switch (match.group(2).toLowerCase(java.util.Locale.ROOT)) {
                    case "h" -> 3_600_000L;
                    case "m" -> 60_000L;
                    default -> 86_400_000L;
                };
                longest = Math.max(longest, Math.multiplyExact(Long.parseLong(match.group(1)), multiplier));
            } catch (ArithmeticException e) {
                throw new IllegalStateException("Cannot parse actual TDengine KEEP; retention is out of range", e);
            }
        }
        return longest;
    }
    /** Reject bad device clocks / Unix seconds before they can poison the oldest durable batch. */
    public void validateIngestWindow(List<Telemetry> rows) {
        long now = System.currentTimeMillis();
        long earliest = Math.max(0, now - properties.getKeepDays() * 86_400_000L);
        long latest = now + 86_400_000L;
        for (Telemetry row : rows) {
            validate(row);
            if (row.getTs() < earliest || row.getTs() > latest)
                throw new BizException("设备时间戳必须为毫秒，且位于最近 " + properties.getKeepDays()
                        + " 天至未来 24 小时内，请校准设备时间");
        }
    }
    public void write(List<Telemetry> rows) {
        if (rows.isEmpty()) return;
        StringBuilder sql = new StringBuilder("INSERT INTO ");
        for (Telemetry row : rows) {
            validate(row);
            sql.append(database).append(".`").append(childTable(row.getDeviceId(), row.getPropertyKey()))
                    .append("` USING ").append(table()).append(" TAGS (").append(row.getDeviceId()).append(',')
                    .append(literal(row.getPropertyKey())).append(") VALUES (").append(row.getTs()).append(',')
                    .append(row.getValue() == null ? "NULL" : row.getValue()).append(',')
                    .append(row.getValueStr() == null ? "NULL" : literal(row.getValueStr())).append(") ");
        }
        execute(sql.toString());
    }
    public List<Telemetry> query(long deviceId, String propertyKey, long start, long end) {
        String filter = " WHERE `device_id`=" + deviceId + " AND `ts` >= " + start + " AND `ts` <= " + end;
        if (propertyKey != null && !propertyKey.isBlank()) filter += " AND `property_key`=" + literal(propertyKey);
        JsonNode result = execute("SELECT CAST(`ts` AS BIGINT), `device_id`, `property_key`, `value`, `value_str` FROM "
                + table() + filter + " ORDER BY `ts` ASC, `property_key` ASC LIMIT " + (properties.getQueryLimit() + 1));
        if (result.path("data").size() > properties.getQueryLimit())
            throw new BizException("历史数据超过 " + properties.getQueryLimit() + " 点，请缩短时间范围或指定属性");
        List<Telemetry> rows = new ArrayList<>();
        for (JsonNode row : result.path("data")) {
            if (!row.isArray() || row.size() != 5 || !row.get(0).canConvertToLong() || !row.get(1).canConvertToLong())
                throw new IllegalStateException("Malformed TDengine telemetry row");
            Telemetry value = new Telemetry();
            value.setTs(row.get(0).longValue()); value.setDeviceId(row.get(1).longValue());
            value.setPropertyKey(row.get(2).asText());
            if (!row.get(3).isNull()) value.setValue(row.get(3).doubleValue());
            if (!row.get(4).isNull()) value.setValueStr(row.get(4).asText());
            rows.add(value);
        }
        return rows;
    }
    public long count(long start, long end) {
        JsonNode rows = execute("SELECT COUNT(*) FROM " + table() + " WHERE `ts` >= " + start + " AND `ts` <= " + end).path("data");
        if (rows.size() != 1 || rows.get(0).size() != 1 || !rows.get(0).get(0).canConvertToLong())
            throw new IllegalStateException("Malformed TDengine count result");
        return rows.get(0).get(0).longValue();
    }
    public void deleteDevice(long deviceId) {
        // DROP all child tables also removes their tags; DELETE alone retains unnecessary child-table metadata.
        JsonNode rows = execute("SELECT DISTINCT TBNAME FROM " + table() + " WHERE `device_id`=" + deviceId).path("data");
        for (JsonNode row : rows) {
            String child = row.get(0).asText();
            if (!child.matches("t_[a-f0-9]{64}")) throw new IllegalStateException("Unexpected TDengine child table name");
            execute("DROP TABLE IF EXISTS " + database + ".`" + child + "`");
        }
    }
    public static String childTable(long deviceId, String propertyKey) {
        try {
            return "t_" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest((deviceId + ":" + propertyKey).getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    public static void validate(Telemetry row) {
        if (row.getDeviceId() == null || row.getDeviceId() < 1 || row.getTs() == null || row.getTs() < 0
                || row.getPropertyKey() == null || row.getPropertyKey().isBlank()
                || row.getPropertyKey().codePointCount(0, row.getPropertyKey().length()) > 64
                || (row.getValueStr() != null && row.getValueStr().codePointCount(0, row.getValueStr().length()) > 255)
                || (row.getValue() != null && !Double.isFinite(row.getValue())))
            throw new IllegalArgumentException("Invalid telemetry device, timestamp, key (64), or value (255)");
        literal(row.getPropertyKey());
        if (row.getValueStr() != null) literal(row.getValueStr());
    }
    /** TDengine uses C-style SQL escapes, so escape backslashes before quote delimiters. */
    static String literal(String value) {
        if (value.indexOf('\0') >= 0) throw new IllegalArgumentException("Telemetry cannot contain NUL");
        return "'" + value.replace("\\", "\\\\").replace("'", "\\'").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t") + "'";
    }
    JsonNode execute(String sql) {
        HttpRequest request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofMillis(properties.getTimeoutMs()))
                .header("Authorization", authorization).header("Content-Type", "text/plain; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(sql, StandardCharsets.UTF_8)).build();
        var pending = http.sendAsync(request, ignored -> new LimitedBodySubscriber());
        try {
            HttpResponse<byte[]> response = pending.get(properties.getTimeoutMs(), java.util.concurrent.TimeUnit.MILLISECONDS);
            if (response.statusCode() != 200) throw new IllegalStateException("TDengine REST HTTP " + response.statusCode());
            JsonNode result = json.readTree(response.body());
            if (result == null || !result.has("code") || !result.path("code").isIntegralNumber()
                    || result.path("code").intValue() != 0)
                throw new IllegalStateException("TDengine REST SQL failed (code=" + (result == null ? "missing" : result.path("code").asText("missing")) + ")");
            if (!result.path("data").isArray()) throw new IllegalStateException("Malformed TDengine REST response");
            return result;
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt(); throw new IllegalStateException("TDengine REST interrupted", e);
        } catch (java.util.concurrent.TimeoutException e) {
            pending.cancel(true);
            throw new IllegalStateException("TDengine REST timeout", e);
        } catch (java.util.concurrent.ExecutionException e) {
            throw new IllegalStateException("TDengine REST unavailable", e.getCause());
        } catch (IOException e) { throw new IllegalStateException("TDengine REST unavailable", e); }
    }
    /** Bounds heap use while preserving HttpClient's request timeout through completion of the body. */
    private static final class LimitedBodySubscriber implements HttpResponse.BodySubscriber<byte[]> {
        private final java.util.concurrent.CompletableFuture<byte[]> result = new java.util.concurrent.CompletableFuture<>();
        private final java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        private java.util.concurrent.Flow.Subscription subscription;
        public java.util.concurrent.CompletionStage<byte[]> getBody() { return result; }
        public void onSubscribe(java.util.concurrent.Flow.Subscription subscription) {
            this.subscription = subscription;
            subscription.request(1);
        }
        public void onNext(List<java.nio.ByteBuffer> buffers) {
            for (var buffer : buffers) {
                if (bytes.size() + buffer.remaining() > 8 * 1024 * 1024) {
                    subscription.cancel();
                    result.completeExceptionally(new IOException("TDengine REST response exceeds 8 MiB; narrow query range"));
                    return;
                }
                byte[] chunk = new byte[buffer.remaining()];
                buffer.get(chunk); bytes.writeBytes(chunk);
            }
            subscription.request(1);
        }
        public void onError(Throwable error) { result.completeExceptionally(error); }
        public void onComplete() { result.complete(bytes.toByteArray()); }
    }
}
