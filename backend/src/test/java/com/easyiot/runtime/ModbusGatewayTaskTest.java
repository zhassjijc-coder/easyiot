package com.easyiot.runtime;

import com.easyiot.entity.*;
import com.easyiot.service.IngestService;
import com.easyiot.support.ModbusTestServer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ModbusGatewayTaskTest {
    @Test
    void splitsMergedReadsWithoutSplittingAMultiWordPoint() throws Exception {
        ObjectMapper json = new ObjectMapper();
        try (var server = new ModbusTestServer(ModbusTestServer::normalReply)) {
            IotGateway gateway = new IotGateway(); gateway.setId(1L);
            gateway.setConfig(json.createObjectNode().put("host", "127.0.0.1").put("port", server.port()));
            var points = json.createArrayNode();
            for (int i = 0; i < 125; i++) {
                points.addObject().put("propertyKey", "p" + i).put("functionCode", 3).put("registerAddress", i);
            }
            points.addObject().put("propertyKey", "wide").put("functionCode", 3)
                    .put("registerAddress", 124).put("modbusDataType", "UINT32");
            IotChannel channel = new IotChannel(); channel.setId(2L); channel.setDeviceSn("TEST"); channel.setPointsJson(points.toString());
            IngestService ingest = mock(IngestService.class);
            GatewayRuntimeManager manager = mock(GatewayRuntimeManager.class);
            ModbusGatewayTask task = new ModbusGatewayTask(gateway, json, ingest, manager);
            task.poll(List.of(channel));
            ArgumentCaptor<Map<String, Object>> values = ArgumentCaptor.forClass(Map.class);
            verify(manager).ingestChannelValues(eq(1L), same(task), same(channel), values.capture(), anyLong());
            assertThat(values.getValue()).hasSize(126).containsEntry("wide", (124L << 16) | 125);
            assertThat(server.requests).hasSize(2);
            verify(manager).onPollSuccess(eq(1L), same(task), anyLong());
            verify(manager, never()).onPollFailure(anyLong(), any(), anyList(), any());
        }
    }
}
