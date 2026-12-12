package com.easyiot.runtime;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.easyiot.entity.IotChannel;
import com.easyiot.entity.IotGateway;
import com.easyiot.mapper.IotChannelMapper;
import com.easyiot.mapper.IotGatewayMapper;
import com.easyiot.mqtt.EmbeddedMqttBroker;
import com.easyiot.service.IngestService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class GatewayRuntimeLifecycleTest {
    private final IngestService ingest = mock(IngestService.class);
    private final IotGatewayMapper gateways = mock(IotGatewayMapper.class);
    private final GatewayRuntimeManager manager = new GatewayRuntimeManager(gateways, mock(IotChannelMapper.class),
            ingest, new ObjectMapper(), mock(EmbeddedMqttBroker.class), mock(com.easyiot.modbus.ModbusTcpServer.class));
    private final GatewayRuntime runtime = new GatewayRuntime(1L);
    private final ModbusGatewayTask oldTask = mock(ModbusGatewayTask.class);
    private final IotChannel channel = new IotChannel();

    @BeforeEach @SuppressWarnings("unchecked") void setup() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "gateway-lifecycle"), IotGateway.class);
        ((Map<Long, GatewayRuntime>) ReflectionTestUtils.getField(manager, "runtimes")).put(1L, runtime);
        channel.setId(2L); channel.setDeviceSn("D-1");
        runtime.syncChannels(Map.of(2L, new String[]{"Channel", "D-1"}));
        runtime.setModbusTask(oldTask); runtime.markRunning();
    }

    @AfterEach void close() { manager.shutdown(); }

    private void staleCallbacks(Object source) {
        manager.ingestChannelValues(1L, source, channel, Map.of("t", 99), 100);
        manager.onPollSuccess(1L, source, 100);
        for (int i = 0; i < 3; i++) manager.onPollFailure(1L, source, List.of(channel), new IllegalStateException("old failure"));
    }

    @Test void stoppedTaskCannotWriteTelemetryOrChangeDeviceAndGatewayStatus() {
        manager.stop(1L); clearInvocations(gateways);
        staleCallbacks(oldTask);
        assertThat(runtime.getStatus()).isEqualTo("STOPPED");
        assertThat(runtime.getSuccessCount()).isZero(); assertThat(runtime.getFailCount()).isZero();
        assertThat(runtime.getChannels().get(2L).getLastValue()).isEmpty();
        verifyNoInteractions(ingest, gateways);
    }

    @Test void oldModbusAndMqttCallbacksCannotPolluteAReplacementTask() {
        MqttGatewayTask oldMqtt = mock(MqttGatewayTask.class);
        runtime.setMqttTask(oldMqtt);
        manager.stop(1L); clearInvocations(gateways);
        ModbusGatewayTask current = mock(ModbusGatewayTask.class);
        runtime.setModbusTask(current); runtime.markRunning();
        staleCallbacks(oldTask); staleCallbacks(oldMqtt);
        assertThat(runtime.getStatus()).isEqualTo("RUNNING");
        assertThat(runtime.getSuccessCount()).isZero(); assertThat(runtime.getFailCount()).isZero();
        verifyNoInteractions(ingest, gateways);
        manager.ingestChannelValues(1L, current, channel, Map.of("t", 21), 200);
        manager.onPollSuccess(1L, current, 200);
        verify(ingest).ingest("D-1", 200L, Map.of("t", 21));
        assertThat(runtime.getChannels().get(2L).getLastValue()).containsEntry("t", 21);
        assertThat(runtime.getSuccessCount()).isEqualTo(1);
    }

    @Test void currentTaskStillMarksDevicesOfflineAtTheFailureThreshold() {
        for (int i = 0; i < 4; i++) manager.onPollFailure(1L, oldTask, List.of(channel), new IllegalStateException("offline"));
        verify(ingest).deviceOffline("D-1");
        assertThat(runtime.getStatus()).isEqualTo("ERROR");
        assertThat(runtime.getFailCount()).isEqualTo(4);
        manager.onPollSuccess(1L, oldTask, 300);
        assertThat(runtime.getStatus()).isEqualTo("RUNNING");
        assertThat(runtime.getLastError()).isNull();
    }
}
