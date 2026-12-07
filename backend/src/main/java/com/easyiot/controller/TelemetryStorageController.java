package com.easyiot.controller;

import com.easyiot.common.Result;
import com.easyiot.telemetry.TelemetryStorage;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.Map;

@RestController
@RequestMapping("/api/system/telemetry-storage")
@RequiredArgsConstructor
public class TelemetryStorageController {
    private final TelemetryStorage storage;
    @GetMapping
    public Result<Map<String, Object>> status() { return Result.ok(storage.status()); }
}
