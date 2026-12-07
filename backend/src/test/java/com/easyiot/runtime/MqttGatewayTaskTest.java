package com.easyiot.runtime;

import com.easyiot.entity.IotGateway;
import com.easyiot.entity.IotChannel;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.junit.jupiter.api.Test;
import java.util.concurrent.atomic.AtomicReference;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class MqttGatewayTaskTest {
    @Test void declaredPayloadIdentityDoesNotAlsoRouteToAnotherDeviceInTheTopic() {
        ObjectMapper json = new ObjectMapper(); IotGateway gateway = new IotGateway(); gateway.setId(1L);
        IotChannel first = new IotChannel(); first.setDeviceSn("DEVICE_A");
        IotChannel second = new IotChannel(); second.setDeviceSn("DEVICE_B");
        GatewayRuntimeManager manager = mock(GatewayRuntimeManager.class);
        when(manager.channelsOf(1L)).thenReturn(List.of(first, second));
        MqttGatewayTask task = new MqttGatewayTask(gateway, json, null, manager);
        task.handleDataMessage("custom/DEVICE_A/data", new MqttMessage(
                "{\"sn\":\"DEVICE_B\",\"timestamp\":123,\"data\":{\"temperature\":25}}".getBytes(StandardCharsets.UTF_8)));
        verify(manager, never()).ingestChannelValues(eq(1L), same(task), same(first), anyMap(), anyLong());
        verify(manager).ingestChannelValues(1L, task, second, Map.of("temperature", 25), 123L);
    }

    @Test void missingPayloadIdentityStillRoutesByAnExactTopicSegment() {
        ObjectMapper json = new ObjectMapper(); IotGateway gateway = new IotGateway(); gateway.setId(1L);
        IotChannel channel = new IotChannel(); channel.setDeviceSn("DEVICE_A");
        GatewayRuntimeManager manager = mock(GatewayRuntimeManager.class);
        when(manager.channelsOf(1L)).thenReturn(List.of(channel));
        MqttGatewayTask task = new MqttGatewayTask(gateway, json, null, manager);
        task.handleDataMessage("custom/DEVICE_AB/data", new MqttMessage(
                "{\"data\":{\"temperature\":25}}".getBytes(StandardCharsets.UTF_8)));
        verify(manager, never()).ingestChannelValues(anyLong(), any(), any(), anyMap(), anyLong());
        task.handleDataMessage("custom/DEVICE_A/data", new MqttMessage(
                "{\"timestamp\":123,\"data\":{\"temperature\":25}}".getBytes(StandardCharsets.UTF_8)));
        verify(manager).ingestChannelValues(1L, task, channel, Map.of("temperature", 25), 123L);
    }

    @Test void shutdownDuringConnectClosesThePendingClientWithoutSubscribingOrRetrying() throws Exception {
        ObjectMapper json = new ObjectMapper(); IotGateway gateway = new IotGateway(); gateway.setId(1L);
        gateway.setConfig(json.readTree("{\"brokerHost\":\"localhost\",\"subscribeTopics\":[\"custom/#\"]}"));
        MqttClient client = mock(MqttClient.class); AtomicReference<MqttGatewayTask> ref = new AtomicReference<>();
        MqttGatewayTask task = new MqttGatewayTask(gateway, json, null, null) {
            @Override protected MqttClient createClient(String url, String id) { return client; }
        };
        ref.set(task);
        doAnswer(invocation -> { ref.get().shutdown(); return null; }).when(client).connect(any(MqttConnectOptions.class));
        assertThatThrownBy(task::connectAndSubscribe).isInstanceOf(InterruptedException.class);
        verify(client, times(1)).connect(any(MqttConnectOptions.class));
        verify(client, never()).subscribe(anyString(), anyInt(), any(org.eclipse.paho.client.mqttv3.IMqttMessageListener.class));
        verify(client, atLeastOnce()).close(true);
        assertThat(task.getClient()).isNull();
    }
}
