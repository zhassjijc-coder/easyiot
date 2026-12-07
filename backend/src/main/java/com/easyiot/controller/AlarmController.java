package com.easyiot.controller;

import com.easyiot.common.PageVO;
import com.easyiot.common.Result;
import com.easyiot.entity.AlarmRecord;
import com.easyiot.entity.AlarmRule;
import com.easyiot.service.AlarmRecordService;
import com.easyiot.service.AlarmRuleService;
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

/**
 * 告警规则与告警记录接口
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class AlarmController {

    private final AlarmRuleService alarmRuleService;
    private final AlarmRecordService alarmRecordService;

    @GetMapping("/alarm-rules")
    public Result<PageVO<AlarmRule>> rules(@RequestParam(defaultValue = "1") long page,
                                           @RequestParam(defaultValue = "10") long size) {
        return Result.ok(alarmRuleService.page(page, size));
    }

    @PostMapping("/alarm-rules")
    public Result<AlarmRule> createRule(@RequestBody AlarmRule rule) {
        return Result.ok(alarmRuleService.create(rule));
    }

    @PutMapping("/alarm-rules/{id}")
    public Result<AlarmRule> updateRule(@PathVariable Long id, @RequestBody AlarmRule rule) {
        return Result.ok(alarmRuleService.update(id, rule));
    }

    @DeleteMapping("/alarm-rules/{id}")
    public Result<Void> deleteRule(@PathVariable Long id) {
        alarmRuleService.delete(id);
        return Result.ok();
    }

    @GetMapping("/alarms")
    public Result<PageVO<AlarmRecord>> alarms(@RequestParam(defaultValue = "1") long page,
                                              @RequestParam(defaultValue = "10") long size,
                                              @RequestParam(required = false) Long deviceId,
                                              @RequestParam(required = false) String status) {
        return Result.ok(alarmRecordService.page(page, size, deviceId, status));
    }

    @PutMapping("/alarms/{id}/handle")
    public Result<AlarmRecord> handle(@PathVariable Long id) {
        return Result.ok(alarmRecordService.handle(id));
    }
}
