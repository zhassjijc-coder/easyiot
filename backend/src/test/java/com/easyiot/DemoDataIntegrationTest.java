package com.easyiot;

import com.easyiot.config.DemoDataInitializer;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;

import java.net.ServerSocket;
import java.nio.file.*;
import javax.sql.DataSource;
import static org.assertj.core.api.Assertions.*;

@EnabledIfSystemProperty(named = "iot.integration", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "iot.telemetry.store=mysql", "iot.demo-data.enabled=false", "iot.simulator.enabled=false", "iot.video.enabled=false"})
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DemoDataIntegrationTest {
    private static final String DATABASE = "easyiot_test_demo_" + System.currentTimeMillis();
    private static final int MQTT = freePort();
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;
    @Autowired PlatformTransactionManager manager;
    @Autowired ApplicationContext context;

    @DynamicPropertySource static void properties(DynamicPropertyRegistry properties) throws Exception {
        Files.createDirectories(Path.of(".cache"));
        Files.writeString(Path.of(".cache/test-databases.txt"), DATABASE + System.lineSeparator(), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        properties.add("spring.datasource.url", () -> url(DATABASE));
        properties.add("spring.datasource.username", () -> System.getenv().getOrDefault("MYSQL_USERNAME", "root"));
        properties.add("spring.datasource.password", () -> System.getenv().getOrDefault("MYSQL_PASSWORD", "root"));
        properties.add("iot.mqtt.port", () -> MQTT);
        properties.add("iot.mqtt.data-path", () -> Path.of(".cache/mqtt", DATABASE).toAbsolutePath().toString());
    }
    static String url(String database) { return "jdbc:mysql://127.0.0.1:3306/" + database + "?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true"; }
    static int freePort() { try (var socket = new ServerSocket(0)) { return socket.getLocalPort(); } catch (Exception e) { throw new IllegalStateException(e); } }

    @Test @Order(1) void disabledModeBootstrapsOnlyAdminAndPreservesChangedPassword() throws Exception {
        assertThat(context.getBeansOfType(DemoDataInitializer.class)).isEmpty();
        assertThat(jdbc.queryForList("SELECT username FROM sys_user", String.class)).containsExactly("admin");
        for (String table : new String[]{"iot_product", "iot_device", "iot_gateway", "iot_channel", "iot_alarm_rule", "iot_telemetry", "iot_system_seed"})
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class)).as(table).isZero();
        jdbc.update("UPDATE sys_user SET password='changed-by-owner' WHERE username='admin'");
        try (var connection = dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/schema.sql"));
        }
        assertThat(jdbc.queryForObject("SELECT password FROM sys_user WHERE username='admin'", String.class)).isEqualTo("changed-by-owner");
    }

    @Test @Order(2) void optInSeedsOnceUsesNaturalReferencesAndNeverRestoresDeletedDemoRows() throws Exception {
        jdbc.update("INSERT INTO iot_product(name,code,protocol,properties) VALUES ('My production product','REAL-PRODUCT','MQTT','[]')");
        jdbc.update("INSERT INTO iot_device(name,sn,product_id,status,enabled) SELECT 'Real device','REAL-001',id,'OFFLINE',1 FROM iot_product WHERE code='REAL-PRODUCT'");
        jdbc.update("INSERT INTO sys_user(username,password,role) VALUES ('existing-user','private-hash','USER')");
        var initializer = new DemoDataInitializer(dataSource, manager);
        initializer.initialize();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM iot_system_seed WHERE seed_key='demo-v1'", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT p.code FROM iot_device d JOIN iot_product p ON p.id=d.product_id WHERE d.sn='TH-001'", String.class)).isEqualTo("TEMP_HUMIDITY_SENSOR");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM iot_channel c JOIN iot_gateway g ON c.gateway_id=g.id WHERE c.device_sn='MB-SIM-001' AND g.name='本地Modbus模拟器'", Long.class)).isEqualTo(1);
        jdbc.update("UPDATE sys_user SET password='demo-user-changed' WHERE username='user'");
        jdbc.update("DELETE FROM iot_channel WHERE device_sn='TH-001'");
        jdbc.update("DELETE FROM iot_device WHERE sn='TH-001'");
        try (var connection = dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/schema.sql"));
        }
        initializer.initialize();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM iot_device WHERE sn='TH-001'", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM iot_channel WHERE device_sn='TH-001'", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM iot_device WHERE sn='REAL-001'", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT password FROM sys_user WHERE username='user'", String.class)).isEqualTo("demo-user-changed");
        assertThat(jdbc.queryForObject("SELECT password FROM sys_user WHERE username='existing-user'", String.class)).isEqualTo("private-hash");
    }

    @Test @Order(3) void partialSeedFailureRollsBackFixturesAndMarkerThenCanRetry() throws Exception {
        String database = DATABASE + "_failure";
        Files.writeString(Path.of(".cache/test-databases.txt"), database + System.lineSeparator(), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        var source = new DriverManagerDataSource(url(database), System.getenv().getOrDefault("MYSQL_USERNAME", "root"), System.getenv().getOrDefault("MYSQL_PASSWORD", "root"));
        try (var connection = source.getConnection()) { ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/schema.sql")); }
        var db = new JdbcTemplate(source);
        var initializer = new DemoDataInitializer(source, new DataSourceTransactionManager(source));
        db.execute("RENAME TABLE iot_device TO iot_device_hidden_for_test");
        try {
            assertThatThrownBy(initializer::initialize).isInstanceOf(RuntimeException.class);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM iot_system_seed", Long.class)).isZero();
            assertThat(db.queryForObject("SELECT COUNT(*) FROM iot_product", Long.class)).isZero();
            assertThat(db.queryForList("SELECT username FROM sys_user", String.class)).containsExactly("admin");
        } finally { db.execute("RENAME TABLE iot_device_hidden_for_test TO iot_device"); }
        initializer.initialize();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM iot_system_seed", Long.class)).isEqualTo(1);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM iot_device", Long.class)).isEqualTo(4);
    }
}
