package com.dji.controller;

import com.dji.common.dto.LogisticsCompanyDTO;
import com.dji.common.PageDTO;
import com.dji.common.PageVO;
import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.entity.LogisticsCompany;
import com.dji.service.LogisticsCompanyService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import java.util.List;

/**
 * 物流公司管理接口 — 纯控制器，业务逻辑见 {@link LogisticsCompanyService}。
 */
@Api(tags = "物流公司管理")
@RestController
@RequestMapping("/api/logistics-company")
@RequiredArgsConstructor
public class LogisticsCompanyController {

    private final LogisticsCompanyService logisticsCompanyService;

    @ApiOperation("分页查询物流公司")
    @GetMapping("/page")
    @RequiresPermission("logistics-company:list")
    public Result<PageVO<LogisticsCompany>> page(PageDTO dto) {
        return Result.ok(logisticsCompanyService.page(dto));
    }

    @ApiOperation("查询所有物流公司")
    @GetMapping("/list")
    @RequiresPermission("logistics-company:list")
    public Result<List<LogisticsCompany>> list() {
        return Result.ok(logisticsCompanyService.list());
    }

    @ApiOperation("根据ID查询物流公司")
    @GetMapping("/{id}")
    @RequiresPermission("logistics-company:query")
    public Result<LogisticsCompany> getById(@PathVariable Long id) {
        return Result.ok(logisticsCompanyService.getById(id));
    }

    @ApiOperation("新增物流公司")
    @PostMapping
    @RequiresPermission("logistics-company:create")
    public Result<Void> add(@Validated(LogisticsCompanyDTO.AddValidator.class) @RequestBody LogisticsCompanyDTO dto) {
        logisticsCompanyService.add(dto);
        return Result.ok();
    }

    @ApiOperation("修改物流公司")
    @PutMapping
    @RequiresPermission("logistics-company:update")
    public Result<Void> update(@RequestBody LogisticsCompanyDTO dto) {
        logisticsCompanyService.update(dto);
        return Result.ok();
    }

    @ApiOperation("删除物流公司")
    @DeleteMapping("/{id}")
    @RequiresPermission("logistics-company:delete")
    public Result<Void> delete(@PathVariable Long id) {
        logisticsCompanyService.delete(id);
        return Result.ok();
    }

    @ApiOperation("启用/禁用物流公司")
    @PutMapping("/status/{id}")
    @RequiresPermission("logistics-company:update")
    public Result<Void> toggleStatus(@PathVariable Long id, @RequestParam Boolean status) {
        logisticsCompanyService.toggleStatus(id, status);
        return Result.ok();
    }
}
