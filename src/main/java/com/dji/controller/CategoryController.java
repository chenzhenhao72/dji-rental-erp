package com.dji.controller;

import com.dji.common.*;
import com.dji.common.dto.CategoryDTO;
import com.dji.entity.Category;
import com.dji.service.CategoryService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 设备分类管理接口
 */
@Api(tags="设备分类管理")
@RestController
@RequestMapping("/api/category")
@RequiredArgsConstructor
public class CategoryController {

    private final CategoryService categoryService;

    @ApiOperation("根据分类和天数计算租赁价格")
    @GetMapping("/calc-price")
    @RequiresPermission("rental-order:list")
    public Result<Map<String, Object>> calcPrice(@RequestParam Long categoryId,
                                                 @RequestParam Integer days) {
        if (days == null || days < 1) {
            throw new IllegalArgumentException("租赁天数必须大于0");
        }
        if (categoryService.getById(categoryId) == null) {
            throw new IllegalArgumentException("设备分类不存在");
        }
        return Result.ok(categoryService.calcPrice(categoryId, days));
    }

    @ApiOperation("分页查询分类")
    @GetMapping("/page")
    @RequiresPermission("category:list")
    public Result<PageVO<Category>> page(PageDTO dto) {
        return Result.ok(categoryService.page(dto));
    }

    @ApiOperation("查询所有分类")
    @GetMapping("/list")
    @RequiresPermission("category:list")
    public Result<List<Category>> list() {
        return Result.ok(categoryService.list());
    }

    @ApiOperation("根据ID查询分类")
    @GetMapping("/{id}")
    @RequiresPermission("category:query")
    public Result<Category> getById(@PathVariable Long id) {
        return Result.ok(categoryService.getById(id));
    }

    @ApiOperation("新增分类")
    @PostMapping
    @RequiresPermission("category:create")
    public Result<Void> add(@Validated(CategoryDTO.AddValidator.class) @RequestBody CategoryDTO dto) {
        categoryService.add(dto);
        return Result.ok();
    }

    @ApiOperation("修改分类")
    @PutMapping
    @RequiresPermission("category:update")
    public Result<Void> update(@RequestBody CategoryDTO dto) {
        categoryService.update(dto);
        return Result.ok();
    }

    @ApiOperation("删除分类")
    @DeleteMapping("/{id}")
    @RequiresPermission("category:delete")
    public Result<Void> delete(@PathVariable Long id) {
        categoryService.delete(id);
        return Result.ok();
    }

    @ApiOperation("启用/禁用分类")
    @PutMapping("/status/{id}")
    @RequiresPermission("category:update")
    public Result<Void> toggleStatus(@PathVariable Long id, @RequestParam Boolean status) {
        categoryService.toggleStatus(id, status);
        return Result.ok();
    }
}
