package com.easyiot.telemetry;

/** Exposes an actionable message without leaking SQL, credentials or telemetry values. */
public class TelemetryStorageException extends IllegalStateException {
    public TelemetryStorageException(String message, Throwable cause) { super(message, cause); }
}
