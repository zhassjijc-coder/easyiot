package com.easyiot.controller;

import com.easyiot.common.Result;
import com.easyiot.entity.Dashboard;
import com.easyiot.service.DashboardService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 看板接口: admin 可见全部,user 仅可见自己的
 */
@RestController
@RequestMapping("/api/dashboards")
@RequiredArgsConstructor
public class DashboardController {

    private final DashboardService dashboardService;

    @GetMapping
    public Result<List<Dashboard>> list() {
        return Result.ok(dashboardService.listVisible());
    }

    @GetMapping("/summaries")
    public Result<List<Dashboard>> summaries() {
        return Result.ok(dashboardService.listVisible(true));
    }

    @GetMapping("/{id}")
    public Result<Dashboard> getById(@PathVariable Long id) {
        return Result.ok(dashboardService.getById(id));
    }

    @PostMapping
    public Result<Dashboard> create(@RequestBody Dashboard dashboard) {
        return Result.ok(dashboardService.create(dashboard));
    }

    @PutMapping("/{id}")
    public Result<Dashboard> update(@PathVariable Long id, @RequestBody Dashboard dashboard) {
        return Result.ok(dashboardService.update(id, dashboard));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        dashboardService.delete(id);
        return Result.ok();
    }
}
