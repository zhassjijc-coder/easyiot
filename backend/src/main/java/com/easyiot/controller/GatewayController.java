package com.easyiot.controller;

import com.easyiot.common.PageVO;
import com.easyiot.common.Result;
import com.easyiot.entity.IotChannel;
import com.easyiot.entity.IotGateway;
import com.easyiot.service.ChannelService;
import com.easyiot.service.GatewayService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 网关/通道接口:
 * 网关 CRUD + start/stop + runtime 状态;通道随网关管理(points 整体保存)
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class GatewayController {

    private final GatewayService gatewayService;
    private final ChannelService channelService;

    // ============ 网关 ============

    @GetMapping("/gateways")
    public Result<PageVO<IotGateway>> page(@RequestParam(defaultValue = "1") long page,
                                           @RequestParam(defaultValue = "50") long size,
                                           @RequestParam(required = false) String keyword) {
        return Result.ok(gatewayService.page(page, size, keyword));
    }

    @GetMapping("/gateways/all")
    public Result<List<IotGateway>> listAll() {
        return Result.ok(gatewayService.listAll());
    }

    @GetMapping("/gateways/{id}")
    public Result<IotGateway> getById(@PathVariable Long id) {
        return Result.ok(gatewayService.getById(id));
    }

    @PostMapping("/gateways")
    public Result<IotGateway> create(@RequestBody IotGateway gateway) {
        return Result.ok(gatewayService.create(gateway));
    }

    @PutMapping("/gateways/{id}")
    public Result<IotGateway> update(@PathVariable Long id, @RequestBody IotGateway gateway) {
        return Result.ok(gatewayService.update(id, gateway));
    }

    @DeleteMapping("/gateways/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        gatewayService.delete(id);
        return Result.ok();
    }

    @PostMapping("/gateways/{id}/start")
    public Result<IotGateway> start(@PathVariable Long id) {
        return Result.ok(gatewayService.start(id));
    }

    @PostMapping("/gateways/{id}/stop")
    public Result<IotGateway> stop(@PathVariable Long id) {
        return Result.ok(gatewayService.stop(id));
    }

    /**
     * 运行状态:{status, lastError, runtimeInfo:{lastPollAt, successCount, failCount, channels:[...]}}
     */
    @GetMapping("/gateways/{id}/runtime")
    public Result<Map<String, Object>> runtime(@PathVariable Long id) {
        return Result.ok(gatewayService.runtimeInfo(id));
    }

    // ============ 通道 ============

    @GetMapping("/gateways/{id}/channels")
    public Result<List<IotChannel>> channels(@PathVariable Long id) {
        return Result.ok(channelService.listByGateway(id));
    }

    @PostMapping("/gateways/{id}/channels")
    public Result<IotChannel> createChannel(@PathVariable Long id, @RequestBody IotChannel channel) {
        return Result.ok(channelService.create(id, channel));
    }

    @GetMapping("/channels/{id}")
    public Result<IotChannel> channel(@PathVariable Long id) {
        return Result.ok(channelService.getById(id));
    }

    @PutMapping("/channels/{id}")
    public Result<IotChannel> updateChannel(@PathVariable Long id, @RequestBody IotChannel channel) {
        return Result.ok(channelService.update(id, channel));
    }

    @DeleteMapping("/channels/{id}")
    public Result<Void> deleteChannel(@PathVariable Long id) {
        channelService.delete(id);
        return Result.ok();
    }
}
