package com.easyiot.telemetry;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import java.util.List;
import static org.assertj.core.api.Assertions.*;

/** Explicit real TDengine 3.x REST integration. Uses and removes only its own unique database. */
@EnabledIfSystemProperty(named = "iot.tdengine.integration", matches = "true")
class TdengineIntegrationTest {
    private static TdengineClient client;
    private static String database;
    private static TdengineProperties settings;
    @BeforeAll static void initialize() {
        var properties = new TdengineProperties();
        properties.setUrl(System.getenv().getOrDefault("IOT_TDENGINE_URL", "http://127.0.0.1:6041"));
        properties.setUsername(System.getenv().getOrDefault("IOT_TDENGINE_USERNAME", "root"));
        properties.setPassword(System.getenv().getOrDefault("IOT_TDENGINE_PASSWORD", "taosdata"));
        database = "easyiot_ts_test_" + System.currentTimeMillis();
        properties.setDatabase(database); properties.setQueryLimit(3);
        settings = properties;
        client = new TdengineClient(properties, new ObjectMapper()); client.initialize();
    }
    @AfterAll static void cleanup() {
        if (client != null && database != null && database.matches("easyiot_ts_test_[0-9]+"))
            client.execute("DROP DATABASE IF EXISTS `" + database + "`");
    }
    @Test void sameTimestampInDifferentPropertyTablesPreservesBothAndRetriesOverwriteIdempotently() {
        long now = System.currentTimeMillis();
        client.write(List.of(TdengineClientTest.row(101, "temperature", 21d, null, now),
                TdengineClientTest.row(101, "humidity", 50d, null, now)));
        client.write(List.of(TdengineClientTest.row(101, "temperature", 22d, null, now)));
        assertThat(client.query(101, null, now, now)).hasSize(2);
        assertThat(client.query(101, "temperature", now, now).get(0).getValue()).isEqualTo(22d);
        assertThat(client.count(now, now)).isEqualTo(2);
    }
    @Test void unicodeQuotesBackslashesAndNewlinesRoundTripExactly() {
        long now = System.currentTimeMillis();
        String key = "温度😀'\\\"", value = "O'Brien\\目录\"😀\n\r\t";
        client.write(List.of(TdengineClientTest.row(102, key, null, value, now)));
        var rows = client.query(102, key, now, now);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).getPropertyKey()).isEqualTo(key);
        assertThat(rows.get(0).getValueStr()).isEqualTo(value);
        assertThat(rows.get(0).getValue()).isNull();
    }
    @Test void rangeFilterAscendingOrderAndPointLimitAreEnforced() {
        long now = System.currentTimeMillis();
        for (int i = 4; i >= 0; i--) client.write(List.of(TdengineClientTest.row(103, "t", (double) i, null, now + i)));
        assertThatThrownBy(() -> client.query(103, null, now + 1, now + 4))
                .isInstanceOf(com.easyiot.common.BizException.class).hasMessageContaining("3");
        var rows = client.query(103, null, now + 1, now + 3);
        assertThat(rows).hasSize(3);
        assertThat(rows).extracting(com.easyiot.entity.Telemetry::getTs).containsExactly(now + 1, now + 2, now + 3);
        assertThat(client.query(103, "other", now, now + 5)).isEmpty();
    }
    @Test void numericAndStringUpdatesClearTheOtherValueAndDeviceDeletionIsScoped() {
        long now = System.currentTimeMillis();
        client.write(List.of(TdengineClientTest.row(104, "t", 1d, null, now), TdengineClientTest.row(105, "t", 2d, null, now)));
        client.write(List.of(TdengineClientTest.row(104, "t", null, "online", now)));
        var row = client.query(104, "t", now, now).get(0);
        assertThat(row.getValue()).isNull(); assertThat(row.getValueStr()).isEqualTo("online");
        client.write(List.of(TdengineClientTest.row(104, "t", 3d, null, now)));
        row = client.query(104, "t", now, now).get(0);
        assertThat(row.getValue()).isEqualTo(3d); assertThat(row.getValueStr()).isNull();
        client.deleteDevice(104); client.deleteDevice(104);
        assertThat(client.query(104, null, now, now)).isEmpty();
        assertThat(client.query(105, null, now, now)).hasSize(1);
    }
    @Test void anExistingShortKeepDatabaseCannotAcceptAConfigurationWithLongerRetention() {
        String shortDatabase = database + "_short";
        try {
            client.execute("CREATE DATABASE `" + shortDatabase + "` PRECISION 'ms' KEEP 7 DURATION 1 VGROUPS 1 BUFFER 16");
            var properties = new TdengineProperties();
            properties.setUrl(settings.getUrl()); properties.setUsername(settings.getUsername());
            properties.setPassword(settings.getPassword()); properties.setDatabase(shortDatabase);
            var incompatible = new TdengineClient(properties, new ObjectMapper());
            assertThatThrownBy(incompatible::initialize).hasMessageContaining("actual KEEP");
            properties.setKeepDays(7);
            var compatible = new TdengineClient(properties, new ObjectMapper());
            compatible.initialize();
            assertThatThrownBy(() -> compatible.validateIngestWindow(List.of(TdengineClientTest.row(1, "t", 1d, null,
                    System.currentTimeMillis() - 10 * 86_400_000L)))).isInstanceOf(com.easyiot.common.BizException.class);
        } finally { client.execute("DROP DATABASE IF EXISTS `" + shortDatabase + "`"); }
    }
}
