package com.easyiot.controller;

import com.easyiot.common.*;
import com.easyiot.entity.VideoBinding;
import com.easyiot.video.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequiredArgsConstructor
public class VideoController {
    private final VideoProperties properties;
    private final VideoService service;

    @GetMapping("/api/features")
    public Result<Map<String, Boolean>> features() { return Result.ok(Map.of("video", properties.isEnabled())); }
    @GetMapping("/api/video/channels")
    public Result<PageVO<VideoClient.Channel>> channels(@RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size, @RequestParam(required = false) String keyword) {
        return Result.ok(service.channels(page, size, keyword));
    }
    @GetMapping("/api/video/bindings")
    public Result<PageVO<VideoBinding>> bindings(@RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size, @RequestParam(required = false) Long deviceId) {
        return Result.ok(service.list(page, size, deviceId));
    }
    @PostMapping("/api/video/bindings")
    public Result<VideoBinding> create(@RequestBody VideoBinding body) { return Result.ok(service.save(null, body)); }
    @PutMapping("/api/video/bindings/{id}")
    public Result<VideoBinding> update(@PathVariable Long id, @RequestBody VideoBinding body) { return Result.ok(service.save(id, body)); }
    @DeleteMapping("/api/video/bindings/{id}")
    public Result<Void> delete(@PathVariable Long id) { service.delete(id); return Result.ok(); }
    public record Offer(String sdp) { }
    @PostMapping("/api/video/bindings/{id}/offer")
    public Result<Map<String, String>> offer(@PathVariable Long id, @RequestBody Offer body) {
        return Result.ok(Map.of("sdp", service.answer(id, body.sdp())));
    }
}
