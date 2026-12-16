package com.dji.controller;

import com.dji.common.*;
import com.dji.common.dto.CashFlowDTO;
import com.dji.common.vo.CashFlowVo;
import com.dji.entity.CashFlow;
import com.dji.service.CashFlowService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 资金流动接口 — 纯控制器，业务逻辑见 {@link CashFlowService}。
 */
@Api(tags="资金流动管理")
@RestController
@RequestMapping("/api/cash-flow")
@RequiredArgsConstructor
public class CashFlowController {

    private final CashFlowService cashFlowService;

    @ApiOperation("分页查询资金流动")
    @GetMapping("/page")
    @RequiresPermission("cash-flow:list")
    public Result<PageVO<CashFlowVo>> page(PageDTO dto) {
        return Result.ok(cashFlowService.page(dto));
    }

    @ApiOperation("根据ID查询资金流动")
    @GetMapping("/{id}")
    @RequiresPermission("cash-flow:query")
    public Result<CashFlow> getById(@PathVariable Long id) {
        return Result.ok(cashFlowService.getById(id));
    }

    @ApiOperation("新增资金流动")
    @PostMapping
    @RequiresPermission("cash-flow:create")
    public Result<Void> add(@RequestBody CashFlowDTO dto) {
        cashFlowService.add(dto);
        return Result.ok();
    }

    @ApiOperation("修改资金流动")
    @PutMapping
    @RequiresPermission("cash-flow:update")
    public Result<Void> update(@RequestBody CashFlowDTO dto) {
        cashFlowService.update(dto);
        return Result.ok();
    }

    @ApiOperation("删除资金流动")
    @DeleteMapping("/{id}")
    @RequiresPermission("cash-flow:delete")
    public Result<Void> delete(@PathVariable Long id) {
        cashFlowService.delete(id);
        return Result.ok();
    }

    @ApiOperation("资金流动汇总")
    @GetMapping("/summary")
    @RequiresPermission("cash-flow:list")
    public Result<Map<String, Object>> summary(PageDTO filter) {
        return Result.ok(cashFlowService.summary(filter));
    }
}
