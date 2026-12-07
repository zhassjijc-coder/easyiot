package com.easyiot.mqtt;

import io.moquette.broker.Server;
import io.moquette.broker.config.IConfig;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class EmbeddedMqttBrokerTest {
    @Test void explicitlyConfiguredLoopbackHostIsPassedToBrokerWithoutOpeningARealListener() throws Exception {
        EmbeddedMqttBroker broker = new EmbeddedMqttBroker(mock(DeviceSessionInterceptor.class));
        ReflectionTestUtils.setField(broker, "host", "127.0.0.1");
        ReflectionTestUtils.setField(broker, "port", 1883);
        ReflectionTestUtils.setField(broker, "dataPath", "test-mqtt-data");
        try (var servers = mockConstruction(Server.class)) {
            broker.start();
            ArgumentCaptor<IConfig> config = ArgumentCaptor.forClass(IConfig.class);
            verify(servers.constructed().get(0)).startServer(config.capture(), anyList());
            assertThat(config.getValue().getProperty(IConfig.HOST_PROPERTY_NAME)).isEqualTo("127.0.0.1");
            assertThat(config.getValue().getProperty(IConfig.PORT_PROPERTY_NAME)).isEqualTo("1883");
            assertThat(config.getValue().getProperty(IConfig.DATA_PATH_PROPERTY_NAME)).isEqualTo("test-mqtt-data");
            broker.stop();
        }
    }
}
