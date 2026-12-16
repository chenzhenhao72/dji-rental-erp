package com.dji.controller;

import com.dji.common.PageDTO;
import com.dji.common.PageVO;
import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.entity.Role;
import com.dji.service.RoleAuthorityService;
import com.dji.service.RoleService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Set;

@Api(tags = "角色管理")
@RestController
@RequestMapping("/api/role")
@RequiredArgsConstructor
public class RoleController {

    private final RoleService roleService;
    private final RoleAuthorityService roleAuthorityService;

    @ApiOperation("分页查询角色")
    @GetMapping("/page")
    @RequiresPermission("role:list")
    public Result<PageVO<Role>> page(PageDTO dto) {
        return Result.ok(roleService.page(dto));
    }

    @ApiOperation("查询所有角色")
    @GetMapping("/list")
    @RequiresPermission("role:list")
    public Result<List<Role>> list() {
        return Result.ok(roleService.listAll());
    }

    @ApiOperation("根据ID查询角色")
    @GetMapping("/{id}")
    @RequiresPermission("role:query")
    public Result<Role> getById(@PathVariable Long id) {
        return Result.ok(roleService.getById(id));
    }

    @ApiOperation("新增角色")
    @PostMapping
    @RequiresPermission("role:create")
    public Result<Void> add(@RequestBody Role role) {
        roleService.add(role);
        return Result.ok();
    }

    @ApiOperation("修改角色")
    @PutMapping
    @RequiresPermission("role:update")
    public Result<Void> update(@RequestBody Role role) {
        roleService.update(role);
        return Result.ok();
    }

    @ApiOperation("删除角色")
    @DeleteMapping("/{id}")
    @RequiresPermission("role:delete")
    public Result<Void> delete(@PathVariable Long id) {
        roleService.delete(id);
        return Result.ok();
    }

    @ApiOperation("获取角色的权限ID列表")
    @GetMapping("/{id}/authorities")
    @RequiresPermission("role:query")
    public Result<Set<Long>> getAuthorities(@PathVariable Long id) {
        return Result.ok(roleAuthorityService.getAuthorityIdsByRoleId(id));
    }

    @ApiOperation("分配权限给角色")
    @PutMapping("/{id}/authorities")
    @RequiresPermission("role:assignAuthorities")
    public Result<Void> assignAuthorities(@PathVariable Long id, @RequestBody List<Long> authorityIds) {
        roleAuthorityService.assignAuthorities(id, authorityIds);
        return Result.ok();
    }
}
