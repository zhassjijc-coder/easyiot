package com.easyiot.controller;

import com.easyiot.common.PageVO;
import com.easyiot.common.Result;
import com.easyiot.entity.Device;
import com.easyiot.entity.Telemetry;
import com.easyiot.service.DeviceService;
import lombok.Data;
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
 * 设备接口: CRUD + 实时值 + 遥测历史 + 命令下发
 */
@RestController
@RequestMapping("/api/devices")
@RequiredArgsConstructor
public class DeviceController {

    private final DeviceService deviceService;

    @GetMapping
    public Result<PageVO<Device>> page(@RequestParam(defaultValue = "1") long page,
                                       @RequestParam(defaultValue = "10") long size,
                                       @RequestParam(required = false) Long productId,
                                       @RequestParam(required = false) String keyword,
                                       @RequestParam(required = false) String status) {
        return Result.ok(deviceService.page(page, size, productId, keyword, status));
    }

    @GetMapping("/{id}")
    public Result<Device> getById(@PathVariable Long id) {
        return Result.ok(deviceService.getById(id));
    }

    @PostMapping
    public Result<Device> create(@RequestBody Device device) {
        return Result.ok(deviceService.create(device));
    }

    @PutMapping("/{id}")
    public Result<Device> update(@PathVariable Long id, @RequestBody Device device) {
        return Result.ok(deviceService.update(id, device));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        deviceService.delete(id);
        return Result.ok();
    }

    @GetMapping("/{id}/realtime")
    public Result<Map<String, Object>> realtime(@PathVariable Long id) {
        return Result.ok(deviceService.realtime(id));
    }

    @GetMapping("/{id}/telemetry")
    public Result<List<Telemetry>> telemetry(@PathVariable Long id,
                                             @RequestParam(required = false) String propertyKey,
                                             @RequestParam(required = false) Long start,
                                             @RequestParam(required = false) Long end) {
        return Result.ok(deviceService.telemetry(id, propertyKey, start, end));
    }

    @PostMapping("/{id}/commands")
    public Result<Map<String, Object>> sendCommand(@PathVariable Long id,
                                                   @RequestBody CommandRequest request) {
        return Result.ok(deviceService.sendCommand(id, request.getCommand(), request.getParams()));
    }

    @Data
    public static class CommandRequest {
        private String command;
        private Map<String, Object> params;
    }
}
