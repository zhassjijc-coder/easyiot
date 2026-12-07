package com.easyiot.telemetry;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "iot.telemetry.tdengine")
public class TdengineProperties {
    private String url = "http://127.0.0.1:6041";
    private String database = "easyiot_ts";
    private String username = "root";
    private String password = "taosdata";
    private int timeoutMs = 5000;
    private int keepDays = 365;
    private int queryLimit = 10000;
}
