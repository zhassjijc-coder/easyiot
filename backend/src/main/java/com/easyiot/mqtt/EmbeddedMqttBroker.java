package com.easyiot.mqtt;

import io.moquette.broker.Server;
import io.moquette.broker.config.IConfig;
import io.moquette.broker.config.MemoryConfig;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Properties;

/**
 * 内嵌 MQTT Broker (Moquette)
 * 应用启动时启动,接受任意设备连接(默认允许匿名),
 * 通过 InterceptHandler 监听设备上下线。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EmbeddedMqttBroker {

    @Getter
    @Value("${iot.mqtt.port:1883}")
    private int port;

    @Value("${iot.mqtt.host:0.0.0.0}")
    private String host;

    @Value("${iot.mqtt.data-path:}")
    private String dataPath;

    private final DeviceSessionInterceptor deviceSessionInterceptor;

    private Server server;

    @PostConstruct
    public void start() {
        try {
            Properties properties = new Properties();
            properties.setProperty(IConfig.PORT_PROPERTY_NAME, String.valueOf(port));
            properties.setProperty(IConfig.HOST_PROPERTY_NAME, host);
            properties.setProperty(IConfig.ALLOW_ANONYMOUS_PROPERTY_NAME, "true");
            properties.setProperty(IConfig.DATA_PATH_PROPERTY_NAME,
                    dataPath == null || dataPath.isBlank()
                            ? System.getProperty("java.io.tmpdir") + java.io.File.separator + "easyiot-moquette"
                            : dataPath);

            server = new Server();
            server.startServer(new MemoryConfig(properties), List.of(deviceSessionInterceptor));
            log.info("embedded MQTT broker started on port {}", port);
        } catch (Exception e) {
            log.error("failed to start embedded MQTT broker", e);
            throw new IllegalStateException("embedded MQTT broker start failed", e);
        }
    }

    @PreDestroy
    public void stop() {
        if (server != null) {
            server.stopServer();
            log.info("embedded MQTT broker stopped");
        }
    }
}
