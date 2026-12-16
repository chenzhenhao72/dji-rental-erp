package com.dji.controller;

import com.dji.common.PageDTO;
import com.dji.common.PageVO;
import com.dji.common.Result;
import com.dji.common.dto.PromoterDTO;
import com.dji.common.RequiresPermission;
import com.dji.entity.Promoter;
import com.dji.service.PromoterService;

import java.util.List;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@Api(tags = "推广员管理")
@RestController
@RequestMapping("/api/promoter")
@RequiredArgsConstructor
public class PromoterController {

    private final PromoterService promoterService;

    @ApiOperation("分页查询推广员")
    @GetMapping("/page")
    @RequiresPermission("promoter:list")
    public Result<PageVO<Promoter>> page(PageDTO dto) {
        return Result.ok(promoterService.page(dto));
    }

    @ApiOperation("查询所有启用的推广员")
    @GetMapping("/list")
    @RequiresPermission("promoter:list")
    public Result<List<Promoter>> list() {
        return Result.ok(promoterService.list());
    }

    @ApiOperation("根据ID查询")
    @GetMapping("/{id}")
    @RequiresPermission("promoter:query")
    public Result<Promoter> getById(@PathVariable Long id) {
        return Result.ok(promoterService.getById(id));
    }

    @ApiOperation("新增推广员")
    @PostMapping
    @RequiresPermission("promoter:create")
    public Result<Void> add(@RequestBody PromoterDTO dto) {
        promoterService.add(dto);
        return Result.ok();
    }

    @ApiOperation("修改推广员")
    @PutMapping
    @RequiresPermission("promoter:update")
    public Result<Void> update(@RequestBody PromoterDTO dto) {
        promoterService.update(dto);
        return Result.ok();
    }

    @ApiOperation("删除推广员")
    @DeleteMapping("/{id}")
    @RequiresPermission("promoter:delete")
    public Result<Void> delete(@PathVariable Long id) {
        promoterService.delete(id);
        return Result.ok();
    }
}
