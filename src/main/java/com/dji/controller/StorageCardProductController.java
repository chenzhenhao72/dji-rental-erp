package com.dji.controller;

import com.dji.common.Auditable;
import com.dji.common.PageVO;
import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.common.dto.storagecard.StorageCardProductQueryDTO;
import com.dji.common.dto.storagecard.StorageCardProductSaveDTO;
import com.dji.common.vo.storagecard.StorageCardOptionsVO;
import com.dji.common.vo.storagecard.StorageCardProductVO;
import com.dji.service.storagecard.StorageCardProductService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import javax.validation.Valid;
import java.util.List;

@Api(tags = "存储卡商品规格")
@RestController
@RequestMapping("/api/storage-card/products")
@RequiredArgsConstructor
public class StorageCardProductController {
    private final StorageCardProductService productService;

    @ApiOperation("查询可用商品规格选项")
    @GetMapping("/options")
    @RequiresPermission("storage-card:list")
    public Result<List<StorageCardOptionsVO.ProductOption>> options() {
        return Result.ok(productService.options());
    }

    @ApiOperation("分页查询商品规格")
    @GetMapping("/page")
    @RequiresPermission("storage-card:product:list")
    public Result<PageVO<StorageCardProductVO>> page(StorageCardProductQueryDTO query) {
        return Result.ok(productService.page(query));
    }

    @ApiOperation("新增商品规格")
    @PostMapping
    @RequiresPermission("storage-card:product:update")
    @Auditable(module = "存储卡", action = "新增商品规格", target = "'商品规格库'", detail = "'创建存储卡预设规格'")
    public Result<StorageCardProductVO> create(@Valid @RequestBody StorageCardProductSaveDTO dto) {
        return Result.ok(productService.create(dto));
    }

    @ApiOperation("修改商品规格")
    @PutMapping("/{id}")
    @RequiresPermission("storage-card:product:update")
    @Auditable(module = "存储卡", action = "修改商品规格", target = "#id", detail = "'修改存储卡预设规格'")
    public Result<StorageCardProductVO> update(@PathVariable Long id, @Valid @RequestBody StorageCardProductSaveDTO dto) {
        return Result.ok(productService.update(id, dto));
    }

    @ApiOperation("删除商品规格")
    @DeleteMapping("/{id}")
    @RequiresPermission("storage-card:product:update")
    @Auditable(module = "存储卡", action = "删除商品规格", target = "#id", detail = "'逻辑删除存储卡预设规格'")
    public Result<Void> delete(@PathVariable Long id) {
        productService.delete(id);
        return Result.ok();
    }
}
