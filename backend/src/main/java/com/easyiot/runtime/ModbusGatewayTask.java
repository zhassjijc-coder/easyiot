package com.easyiot.runtime;

import com.easyiot.entity.IotChannel;
import com.easyiot.entity.IotGateway;
import com.easyiot.modbus.ModbusPointMapping;
import com.easyiot.modbus.ModbusTcpClient;
import com.easyiot.modbus.ModbusTcpServer;
import com.easyiot.service.IngestService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MODBUS_TCP 网关采集任务:
 * 按网关 config(host/port/unitId)连接从站,遍历其全部通道的自定义点位,
 * 同功能码连续地址合并批量读(复用 {@link ModbusTcpClient#readBlocks}),
 * 解码出 propertyKey→value 后调用 {@link IngestService#ingest}(数据归属通道 deviceSn)。
 * 复用现有协议栈代码,不重写协议实现。
 */
@Slf4j
public class ModbusGatewayTask {

    /** 默认轮询周期(毫秒) */
    public static final int DEFAULT_POLL_INTERVAL_MS = 3000;
    /** 默认从站端口 */
    public static final int DEFAULT_PORT = 502;

    private final IotGateway gateway;
    private final ObjectMapper objectMapper;
    private final IngestService ingestService;
    private final GatewayRuntimeManager manager;
    private ModbusTcpServer.Binding binding;

    void listen(ModbusTcpServer server) {
        binding = server.register(gateway, timeoutMs(gateway), () -> manager.disconnected(gateway.getId(), this));
    }

    void stop() {
        if (binding != null) binding.close();
    }

    boolean isReverse() { return binding != null; }

    boolean ready() { return binding == null || binding.client() != null; }

    public ModbusGatewayTask(IotGateway gateway, ObjectMapper objectMapper,
                             IngestService ingestService, GatewayRuntimeManager manager) {
        this.gateway = gateway;
        this.objectMapper = objectMapper;
        this.ingestService = ingestService;
        this.manager = manager;
    }

    /**
     * 解析网关 config 中的轮询周期
     */
    public static long pollIntervalMs(IotGateway gateway) {
        JsonNode config = gateway.getConfig();
        if (config != null && config.hasNonNull("pollIntervalMs") && config.get("pollIntervalMs").canConvertToInt()) {
            long ms = config.get("pollIntervalMs").asLong();
            if (ms > 0) {
                return ms;
            }
        }
        return DEFAULT_POLL_INTERVAL_MS;
    }

    public static String host(IotGateway gateway) {
        JsonNode config = gateway.getConfig();
        return config != null && config.hasNonNull("host") ? config.get("host").asText("127.0.0.1") : "127.0.0.1";
    }

    public static int port(IotGateway gateway) {
        JsonNode config = gateway.getConfig();
        if (config != null && config.hasNonNull("port") && config.get("port").canConvertToInt()) {
            int port = config.get("port").asInt();
            if (port > 0) {
                return port;
            }
        }
        return DEFAULT_PORT;
    }

    public static int unitId(IotGateway gateway) {
        JsonNode config = gateway.getConfig();
        if (config != null && config.hasNonNull("unitId") && config.get("unitId").canConvertToInt()
                && config.get("unitId").asInt() > 0) {
            return config.get("unitId").asInt();
        }
        return 1;
    }

    public static int timeoutMs(IotGateway gateway) {
        JsonNode config = gateway.getConfig();
        JsonNode timeout = config == null ? null : config.get("timeoutMs");
        return timeout != null && timeout.isIntegralNumber() && timeout.canConvertToInt()
                && timeout.asInt() > 0 && timeout.asInt() <= 60000
                ? timeout.asInt() : ModbusTcpClient.DEFAULT_TIMEOUT_MS;
    }

    /**
     * 解析通道 points JSON 数组为点位映射列表(复用 ModbusPointMapping.fromJson)
     */
    public static List<ModbusPointMapping> parsePoints(ObjectMapper objectMapper, IotChannel channel) {
        List<ModbusPointMapping> mappings = new ArrayList<>();
        String json = channel.getPointsJson();
        if (json == null || json.isBlank()) {
            return mappings;
        }
        try {
            JsonNode points = objectMapper.readTree(json);
            if (points.isArray()) {
                for (JsonNode point : points) {
                    ModbusPointMapping mapping = ModbusPointMapping.fromJson(point);
                    if (mapping != null) {
                        mappings.add(mapping);
                    }
                }
            }
        } catch (Exception e) {
            log.warn("parse channel modbus points failed: channel={} - {}", channel.getId(), e.getMessage());
        }
        return mappings;
    }

    /**
     * 执行一轮采集:所有通道按各自点位读取并 ingest
     */
    public void poll(List<IotChannel> channels) {
        long ts = System.currentTimeMillis();
        Exception failure = null;
        boolean sampled = false;
        // close() only releases outgoing sockets. A persistent session is owned by the binding.
        try (ModbusTcpClient client = binding == null
                ? new ModbusTcpClient(host(gateway), port(gateway), timeoutMs(gateway)) : binding.client()) {
            if (client == null) return;
            for (IotChannel channel : channels) {
                List<ModbusPointMapping> mappings = parsePoints(objectMapper, channel);
                if (mappings.isEmpty()) {
                    continue; // 通道未定义点位,跳过
                }
                Map<String, Object> values = readChannelValues(client, unitId(gateway), mappings);
                if (!values.isEmpty()) {
                    if (binding != null && binding.client() != client) return;
                    manager.ingestChannelValues(gateway.getId(), this, channel, values, ts);
                    sampled = true;
                }
            }
        } catch (Exception e) {
            failure = e;
        }
        if (failure != null) {
            manager.onPollFailure(gateway.getId(), this, channels, failure);
        } else if (sampled) {
            manager.onPollSuccess(gateway.getId(), this, ts);
        }
    }

    /**
     * 单通道读取:按功能码分组、同 FC 连续地址合并批量读后逐点解码
     */
    private Map<String, Object> readChannelValues(ModbusTcpClient client, int unitId,
                                                  List<ModbusPointMapping> mappings) throws IOException {
        Map<Integer, List<ModbusPointMapping>> byFc = new HashMap<>();
        for (ModbusPointMapping m : mappings) {
            byFc.computeIfAbsent(m.functionCode(), k -> new ArrayList<>()).add(m);
        }
        Map<String, Object> values = new LinkedHashMap<>();
        for (Map.Entry<Integer, List<ModbusPointMapping>> entry : byFc.entrySet()) {
            int fc = entry.getKey();
            List<ModbusPointMapping> points = entry.getValue();
            points.sort(Comparator.comparingInt(ModbusPointMapping::registerAddress));
            for (int[] range : mergeRanges(points, ModbusTcpClient.isReadBitsFc(fc) ? 2000 : 125)) {
                List<ModbusTcpClient.RegisterBlock> blocks =
                        ModbusTcpClient.readBlocks(client, unitId, fc, List.of(range));
                for (ModbusTcpClient.RegisterBlock block : blocks) {
                    for (ModbusPointMapping point : points) {
                        int start = point.registerAddress();
                        int end = start + point.registerLength();
                        if (start >= block.startAddress() && end <= block.startAddress() + block.registers().length) {
                            byte[] raw = block.bytesAt(start - block.startAddress(), point.registerLength());
                            Object value = point.dataType().decode(raw, point.byteOrder(), point.bitIndex());
                            values.put(point.propertyKey(), point.applyScale(value));
                        }
                    }
                }
            }
        }
        return values;
    }

    /**
     * 同功能码内把连续(含重叠)地址的点位合并为 [start, count] 读区间
     */
    private List<int[]> mergeRanges(List<ModbusPointMapping> points, int maxCount) throws IOException {
        List<int[]> ranges = new ArrayList<>();
        Integer start = null;
        int end = -1;
        for (ModbusPointMapping p : points) {
            int s = p.registerAddress();
            int e = s + Math.max(p.registerLength(), 1);
            if (s < 0 || e > 65536 || p.registerLength() < 1 || p.registerLength() > maxCount) {
                throw new IOException("invalid modbus point range: " + p.propertyKey());
            }
            if (start == null) {
                start = s;
                end = e;
            } else if (s <= end && Math.max(end, e) - start <= maxCount) {
                end = Math.max(end, e);
            } else {
                ranges.add(new int[]{start, end - start});
                start = s;
                end = e;
            }
        }
        if (start != null) {
            ranges.add(new int[]{start, end - start});
        }
        return ranges;
    }
}
