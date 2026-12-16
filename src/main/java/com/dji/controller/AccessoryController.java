package com.dji.controller;

import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.entity.Accessory;
import com.dji.service.AccessoryService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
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

/**
 * 配件档案管理接口。
 */
@Api(tags = "配件档案")
@RestController
@RequestMapping("/api/accessory")
@RequiredArgsConstructor
public class AccessoryController {

    private final AccessoryService accessoryService;

    @ApiOperation("配件列表（含总数/在租/可用）")
    @GetMapping("/list")
    @RequiresPermission("accessory:list")
    public Result<List<Accessory>> list(@RequestParam(required = false) String keyword,
                                        @RequestParam(required = false) Long categoryId,
                                        @RequestParam(required = false, defaultValue = "false") boolean onlyEnabled) {
        return Result.ok(accessoryService.list(keyword, categoryId, onlyEnabled));
    }

    /**
     * 订单表单用的可选配件。
     * <p>权限刻意用 rental-order:list 而不是 accessory:list：下单的人未必管配件档案，
     * 但一定要能看到能选什么、还剩几件。</p>
     */
    @ApiOperation("订单可选配件（按机型过滤，返回实时可用量）")
    @GetMapping("/options")
    @RequiresPermission("rental-order:list")
    public Result<List<Accessory>> options(@RequestParam(required = false) Long categoryId,
                                           @RequestParam(required = false) Long excludeOrderId) {
        return orderOptions(categoryId, excludeOrderId);
    }

    /**
     * 兼容已加载旧前端脚本的订单编辑弹窗；和 GET 使用同一只读查询，未写入配件或订单数据。
     */
    @ApiOperation("兼容旧前端的订单可选配件查询")
    @PostMapping("/options")
    @RequiresPermission("rental-order:list")
    public Result<List<Accessory>> optionsForLegacyPost(@RequestParam(required = false) Long categoryId,
                                                         @RequestParam(required = false) Long excludeOrderId) {
        return orderOptions(categoryId, excludeOrderId);
    }

    private Result<List<Accessory>> orderOptions(Long categoryId, Long excludeOrderId) {
        return Result.ok(accessoryService.optionsForOrder(categoryId, excludeOrderId));
    }

    @ApiOperation("配件详情")
    @GetMapping("/{id}")
    @RequiresPermission("accessory:list")
    public Result<Accessory> detail(@PathVariable Long id) {
        return Result.ok(accessoryService.detail(id));
    }

    @ApiOperation("新增配件")
    @PostMapping
    @RequiresPermission("accessory:create")
    public Result<Void> create(@RequestBody Accessory accessory) {
        accessory.setId(null);
        accessoryService.create(accessory);
        return Result.ok();
    }

    @ApiOperation("修改配件")
    @PutMapping
    @RequiresPermission("accessory:update")
    public Result<Void> update(@RequestBody Accessory accessory) {
        if (accessory.getId() == null) {
            return Result.fail("缺少配件ID");
        }
        accessoryService.update(accessory);
        return Result.ok();
    }

    @ApiOperation("删除配件")
    @DeleteMapping("/{id}")
    @RequiresPermission("accessory:delete")
    public Result<Void> delete(@PathVariable Long id) {
        accessoryService.delete(id);
        return Result.ok();
    }
}
