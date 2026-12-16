package com.dji.controller;

import com.dji.common.Result;
import com.dji.common.dto.PlatformOrderDTO;
import com.dji.common.dto.DepositPlatformDTO;
import com.dji.common.dto.DepositPlatformMerchantDTO;
import com.dji.common.vo.DepositPlatformTreeVO;
import com.dji.common.RequiresPermission;
import com.dji.entity.DepositPlatform;
import com.dji.service.DepositPlatformService;
import com.dji.service.DepositPlatformMerchantService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Api(tags = "免押平台管理")
@RestController
@RequestMapping("/api/deposit-platform")
@RequiredArgsConstructor
public class DepositPlatformController {

    private final DepositPlatformService depositPlatformService;
    private final DepositPlatformMerchantService merchantService;

    @ApiOperation("查询免押平台商户树")
    @GetMapping("/tree")
    @RequiresPermission("deposit-platform:list")
    public Result<List<DepositPlatformTreeVO>> tree() {
        return Result.ok(depositPlatformService.tree());
    }

    @ApiOperation("新增免押平台商户")
    @PostMapping("/{platformId}/merchants")
    @RequiresPermission("deposit-platform:create")
    public Result<Void> addMerchant(@PathVariable Long platformId, @RequestBody DepositPlatformMerchantDTO dto) {
        merchantService.add(platformId, dto);
        return Result.ok();
    }

    @ApiOperation("修改免押平台商户")
    @PutMapping("/merchants")
    @RequiresPermission("deposit-platform:update")
    public Result<Void> updateMerchant(@RequestBody DepositPlatformMerchantDTO dto) {
        merchantService.update(dto);
        return Result.ok();
    }

    @ApiOperation("设置默认免押商户")
    @PutMapping("/merchants/{id}/default")
    @RequiresPermission("deposit-platform:update")
    public Result<Void> setDefaultMerchant(@PathVariable Long id) {
        merchantService.setDefault(id);
        return Result.ok();
    }

    @ApiOperation("删除免押商户")
    @DeleteMapping("/merchants/{id}")
    @RequiresPermission("deposit-platform:delete")
    public Result<Void> deleteMerchant(@PathVariable Long id) {
        merchantService.delete(id);
        return Result.ok();
    }

    @ApiOperation("调整父平台排序")
    @PutMapping("/reorder")
    @RequiresPermission("deposit-platform:update")
    public Result<Void> reorder(@RequestBody PlatformOrderDTO dto) {
        depositPlatformService.reorder(dto == null ? null : dto.getIds());
        return Result.ok();
    }

    @ApiOperation("查询所有免押平台")
    @GetMapping("/list")
    @RequiresPermission("deposit-platform:list")
    public Result<List<DepositPlatform>> list() {
        return Result.ok(depositPlatformService.list());
    }

    @ApiOperation("根据ID查询")
    @GetMapping("/{id}")
    @RequiresPermission("deposit-platform:query")
    public Result<DepositPlatform> getById(@PathVariable Long id) {
        return Result.ok(depositPlatformService.getById(id));
    }

    @ApiOperation("新增免押平台")
    @PostMapping
    @RequiresPermission("deposit-platform:create")
    public Result<Void> add(@RequestBody DepositPlatformDTO dto) {
        depositPlatformService.add(dto);
        return Result.ok();
    }

    @ApiOperation("修改免押平台")
    @PutMapping
    @RequiresPermission("deposit-platform:update")
    public Result<Void> update(@RequestBody DepositPlatformDTO dto) {
        depositPlatformService.update(dto);
        return Result.ok();
    }

    @ApiOperation("删除免押平台")
    @DeleteMapping("/{id}")
    @RequiresPermission("deposit-platform:delete")
    public Result<Void> delete(@PathVariable Long id) {
        depositPlatformService.delete(id);
        return Result.ok();
    }

    @ApiOperation("回填历史订单免押平台（免押类型订单设为默认免押平台）")
    @PostMapping("/backfill")
    @RequiresPermission("deposit-platform:update")
    public Result<Integer> backfillOrders() {
        int count = depositPlatformService.backfillOrders();
        return Result.ok(count);
    }
}
