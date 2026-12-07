package com.easyiot.video;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Optional integration: no network connection is made during application startup. */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "iot.video")
public class VideoProperties {
    private boolean enabled;
    private String baseUrl = "http://127.0.0.1:15123";
    private String apiSecret = "";
    private String username = "";
    private String password = "";
}
