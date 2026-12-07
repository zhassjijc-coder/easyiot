package com.easyiot.telemetry;

import com.easyiot.mapper.DeviceMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
@Component
@ConditionalOnProperty(name = "iot.telemetry.store", havingValue = "tdengine", matchIfMissing = true)
public class TelemetryOutboxWorker {
    private final TelemetryOutbox outbox;
    private final TdengineClient client;
    private final DeviceMapper devices;
    private final TelemetryOutboxProperties properties;
    private final TransactionTemplate transaction;
    public TelemetryOutboxWorker(TelemetryOutbox outbox, TdengineClient client, DeviceMapper devices,
                                 TelemetryOutboxProperties properties, PlatformTransactionManager manager) {
        this.outbox = outbox; this.client = client; this.devices = devices; this.properties = properties;
        transaction = new TransactionTemplate(manager);
        if (properties.getBatchSize() < 1 || properties.getBatchSize() > 1000 || properties.getRetryDelayMs() < 100
                || properties.getRetryDelayMs() > 60000)
            throw new IllegalArgumentException("Invalid telemetry outbox batch-size or retry-delay-ms");
    }
    @Scheduled(fixedDelayString = "${iot.telemetry.outbox.poll-interval-ms:1000}", initialDelayString = "${iot.telemetry.outbox.poll-interval-ms:1000}", scheduler = "telemetryOutboxScheduler")
    public synchronized void deliver() {
        int remaining = properties.getBatchSize();
        long deadline = System.nanoTime() + java.time.Duration.ofSeconds(5).toNanos();
        while (remaining > 0 && System.nanoTime() < deadline) {
            var candidates = outbox.due(System.currentTimeMillis(), remaining);
            if (candidates.isEmpty()) break;
            for (TelemetryOutbox.Entry candidate : candidates) {
                if (remaining-- <= 0 || System.nanoTime() >= deadline) return;
                try {
                    transaction.executeWithoutResult(status -> {
                        boolean exists = devices.selectForUpdate(candidate.deviceId()) != null;
                        TelemetryOutbox.Entry current = outbox.lock(candidate.id());
                        if (current == null || current.nextAttemptAt() > System.currentTimeMillis()) return;
                        if (exists) client.write(outbox.decode(current));
                        outbox.remove(current.id());
                    });
                } catch (RuntimeException e) {
                    long delay = Math.min(60000, properties.getRetryDelayMs() * (1L << Math.min(6, candidate.attempts())));
                    outbox.failed(candidate, System.currentTimeMillis() + delay, e.getMessage());
                    // No SQL, credentials, or telemetry values in the log. Persisted batches remain available for retry.
                    log.warn("TDengine delivery failed: batch={}, device={}, attempt={}, retryInMs={}, reason={}",
                            candidate.id(), candidate.deviceId(), candidate.attempts() + 1, delay, e.getMessage());
                }
            }
        }
    }
}
