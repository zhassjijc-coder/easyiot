package com.easyiot.config;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;

/** Optional fixtures are a one-time, transactional operation per MySQL database. */
@Slf4j
@Component
@DependsOnDatabaseInitialization
@ConditionalOnProperty(name = "iot.demo-data.enabled", havingValue = "true")
public class DemoDataInitializer {
    private final DataSource dataSource;
    private final TransactionTemplate transaction;

    public DemoDataInitializer(DataSource dataSource, PlatformTransactionManager manager) {
        this.dataSource = dataSource;
        this.transaction = new TransactionTemplate(manager);
    }

    @PostConstruct
    public void initialize() {
        Boolean created = transaction.execute(status -> {
            JdbcTemplate jdbc = new JdbcTemplate(dataSource);
            // Unique-key locking serializes concurrent initializers. The marker rolls back on failure.
            int inserted = jdbc.update("INSERT IGNORE INTO iot_system_seed(seed_key,initialized_at) VALUES (?,?)",
                    "demo-v1", System.currentTimeMillis());
            if (inserted == 0) return false;
            var connection = DataSourceUtils.getConnection(dataSource);
            try {
                ScriptUtils.executeSqlScript(connection, new EncodedResource(new ClassPathResource("db/demo-data.sql"), StandardCharsets.UTF_8));
            } finally {
                DataSourceUtils.releaseConnection(connection, dataSource);
            }
            return true;
        });
        log.info(Boolean.TRUE.equals(created) ? "Optional demo data initialized once" : "Demo data already initialized; no fixtures recreated");
    }
}
