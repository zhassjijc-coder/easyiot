package com.easyiot.controller;

import com.easyiot.common.Result;
import com.easyiot.entity.CloudScene;
import com.easyiot.service.CloudSceneService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 云组态场景接口：管理员可访问全部场景，普通用户仅访问自己的场景。 */
@RestController
@RequestMapping("/api/cloud-scenes")
@RequiredArgsConstructor
public class CloudSceneController {
    private final CloudSceneService cloudSceneService;

    @GetMapping
    public Result<List<CloudScene>> list() {
        return Result.ok(cloudSceneService.listVisible());
    }

    @GetMapping("/summaries")
    public Result<List<CloudScene>> summaries() {
        return Result.ok(cloudSceneService.listVisible(true));
    }

    @GetMapping("/{id}")
    public Result<CloudScene> getById(@PathVariable Long id) {
        return Result.ok(cloudSceneService.getById(id));
    }

    @PostMapping
    public Result<CloudScene> create(@RequestBody CloudScene scene) {
        return Result.ok(cloudSceneService.create(scene));
    }

    @PutMapping("/{id}")
    public Result<CloudScene> update(@PathVariable Long id, @RequestBody CloudScene scene) {
        return Result.ok(cloudSceneService.update(id, scene));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        cloudSceneService.delete(id);
        return Result.ok();
    }
}
