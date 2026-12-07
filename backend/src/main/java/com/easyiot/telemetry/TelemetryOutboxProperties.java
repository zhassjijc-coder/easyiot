package com.easyiot.telemetry;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "iot.telemetry.outbox")
public class TelemetryOutboxProperties {
    private int batchSize = 100;
    private long retryDelayMs = 5000;
}
