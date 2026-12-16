package com.dji.controller;

import com.dji.common.Result;
import com.dji.common.dto.PlatformOrderDTO;
import com.dji.common.dto.PlatformDTO;
import com.dji.common.dto.PlatformMerchantDTO;
import com.dji.common.vo.PlatformTreeVO;
import com.dji.common.RequiresPermission;
import com.dji.entity.Platform;
import com.dji.service.PlatformService;
import com.dji.service.PlatformMerchantService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 运营平台管理接口。
 */
@Api(tags = "运营平台管理")
@RestController
@RequestMapping("/api/platform")
@RequiredArgsConstructor
public class PlatformController {

    private final PlatformService platformService;
    private final PlatformMerchantService merchantService;

    @ApiOperation("查询平台商户树")
    @GetMapping("/tree")
    @RequiresPermission("platform:list")
    public Result<List<PlatformTreeVO>> tree() {
        return Result.ok(platformService.tree());
    }

    @ApiOperation("新增平台商户")
    @PostMapping("/{platformId}/merchants")
    @RequiresPermission("platform:create")
    public Result<Void> addMerchant(@PathVariable Long platformId, @RequestBody PlatformMerchantDTO dto) {
        merchantService.add(platformId, dto);
        return Result.ok();
    }

    @ApiOperation("修改平台商户")
    @PutMapping("/merchants")
    @RequiresPermission("platform:update")
    public Result<Void> updateMerchant(@RequestBody PlatformMerchantDTO dto) {
        merchantService.update(dto);
        return Result.ok();
    }

    @ApiOperation("设置默认平台商户")
    @PutMapping("/merchants/{id}/default")
    @RequiresPermission("platform:update")
    public Result<Void> setDefaultMerchant(@PathVariable Long id) {
        merchantService.setDefault(id);
        return Result.ok();
    }

    @ApiOperation("删除平台商户")
    @DeleteMapping("/merchants/{id}")
    @RequiresPermission("platform:delete")
    public Result<Void> deleteMerchant(@PathVariable Long id) {
        merchantService.delete(id);
        return Result.ok();
    }

    @ApiOperation("调整父平台排序")
    @PutMapping("/reorder")
    @RequiresPermission("platform:update")
    public Result<Void> reorder(@RequestBody PlatformOrderDTO dto) {
        platformService.reorder(dto == null ? null : dto.getIds());
        return Result.ok();
    }

    @ApiOperation("查询所有平台")
    @GetMapping("/list")
    @RequiresPermission("platform:list")
    public Result<List<Platform>> list() {
        return Result.ok(platformService.list());
    }

    @ApiOperation("根据ID查询")
    @GetMapping("/{id}")
    @RequiresPermission("platform:query")
    public Result<Platform> getById(@PathVariable Long id) {
        return Result.ok(platformService.getById(id));
    }

    @ApiOperation("新增平台")
    @PostMapping
    @RequiresPermission("platform:create")
    public Result<Void> add(@RequestBody PlatformDTO dto) {
        platformService.add(dto);
        return Result.ok();
    }

    @ApiOperation("修改平台")
    @PutMapping
    @RequiresPermission("platform:update")
    public Result<Void> update(@RequestBody PlatformDTO dto) {
        platformService.update(dto);
        return Result.ok();
    }

    @ApiOperation("删除平台")
    @DeleteMapping("/{id}")
    @RequiresPermission("platform:delete")
    public Result<Void> delete(@PathVariable Long id) {
        platformService.delete(id);
        return Result.ok();
    }

    @ApiOperation("回填历史订单平台（无平台ID的订单设为默认平台）")
    @PostMapping("/backfill")
    @RequiresPermission("platform:update")
    public Result<Integer> backfillOrders() {
        int count = platformService.backfillOrders();
        return Result.ok(count);
    }
}
