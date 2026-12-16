package com.dji.controller;

import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.entity.Authority;
import com.dji.service.AuthorityService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Api(tags = "权限管理")
@RestController
@RequestMapping("/api/authority")
@RequiredArgsConstructor
public class AuthorityController {

    private final AuthorityService authorityService;

    @ApiOperation("查询权限树")
    @GetMapping("/tree")
    @RequiresPermission("authority:list")
    public Result<List<Authority>> tree() {
        return Result.ok(authorityService.tree());
    }

    @ApiOperation("根据ID查询权限")
    @GetMapping("/{id}")
    @RequiresPermission("authority:query")
    public Result<Authority> getById(@PathVariable Long id) {
        return Result.ok(authorityService.getById(id));
    }

    @ApiOperation("新增权限")
    @PostMapping
    @RequiresPermission("authority:create")
    public Result<Void> add(@RequestBody Authority authority) {
        authorityService.add(authority);
        return Result.ok();
    }

    @ApiOperation("修改权限")
    @PutMapping
    @RequiresPermission("authority:update")
    public Result<Void> update(@RequestBody Authority authority) {
        authorityService.update(authority);
        return Result.ok();
    }

    @ApiOperation("删除权限")
    @DeleteMapping("/{id}")
    @RequiresPermission("authority:delete")
    public Result<Void> delete(@PathVariable Long id) {
        authorityService.delete(id);
        return Result.ok();
    }

    @ApiOperation("启用/禁用权限")
    @PutMapping("/status/{id}")
    @RequiresPermission("authority:update")
    public Result<Void> toggleStatus(@PathVariable Long id, @RequestParam Boolean status) {
        authorityService.toggleStatus(id, status);
        return Result.ok();
    }
}
