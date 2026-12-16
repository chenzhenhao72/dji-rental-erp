package com.dji.controller;

import com.dji.common.Auditable;
import com.dji.common.PageVO;
import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.common.dto.storagecard.StorageCardAfterSaleSaveDTO;
import com.dji.common.dto.storagecard.StorageCardInsuredReturnDTO;
import com.dji.common.dto.storagecard.StorageCardOrderQueryDTO;
import com.dji.common.dto.storagecard.StorageCardOrderSaveDTO;
import com.dji.common.vo.storagecard.StorageCardAfterSaleVO;
import com.dji.common.vo.storagecard.StorageCardOptionsVO;
import com.dji.common.vo.storagecard.StorageCardOrderVO;
import com.dji.security.SecurityUtils;
import com.dji.service.storagecard.StorageCardOrderService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import javax.servlet.http.HttpServletResponse;
import javax.validation.Valid;

@Api(tags = "存储卡销售台账")
@RestController
@RequestMapping("/api/storage-card")
@RequiredArgsConstructor
public class StorageCardOrderController {
    private final StorageCardOrderService service;

    @ApiOperation("存储卡订单表单选项")
    @GetMapping("/options") @RequiresPermission("storage-card:list")
    public Result<StorageCardOptionsVO> options() { return Result.ok(service.options()); }

    @ApiOperation("分页查询存储卡销售台账")
    @GetMapping("/orders/page") @RequiresPermission("storage-card:list")
    public Result<PageVO<StorageCardOrderVO>> page(StorageCardOrderQueryDTO query) { return Result.ok(service.page(query)); }

    @ApiOperation("查询存储卡订单详情")
    @GetMapping("/orders/{id}") @RequiresPermission("storage-card:query")
    public Result<StorageCardOrderVO> detail(@PathVariable Long id) { return Result.ok(service.detail(id)); }

    @ApiOperation("新建存储卡销售订单")
    @PostMapping("/orders") @RequiresPermission("storage-card:create")
    @Auditable(module = "存储卡", action = "新增销售订单", target = "'存储卡台账'", detail = "'创建销售台账；成本、费率与利润不进入公共日志'")
    public Result<StorageCardOrderVO> create(@Valid @RequestBody StorageCardOrderSaveDTO dto) { return Result.ok(service.create(dto)); }

    @ApiOperation("修改存储卡销售订单")
    @PutMapping("/orders/{id}") @RequiresPermission("storage-card:update")
    @Auditable(module = "存储卡", action = "修改销售订单", target = "#id", detail = "'修改存储卡业务字段；财务字段由管理员专用接口处理'")
    public Result<StorageCardOrderVO> update(@PathVariable Long id, @Valid @RequestBody StorageCardOrderSaveDTO dto) { return Result.ok(service.update(id, dto)); }

    @ApiOperation("登记存储卡售后问题")
    @PostMapping("/orders/{id}/after-sales") @RequiresPermission("storage-card:after-sale")
    @Auditable(module = "存储卡", action = "登记售后问题", target = "#id", detail = "'登记售后事项；金额待管理员核验'")
    public Result<StorageCardAfterSaleVO> createAfterSale(@PathVariable Long id, @Valid @RequestBody StorageCardAfterSaleSaveDTO dto) {
        return Result.ok(service.createAfterSale(id, dto));
    }

    @ApiOperation("修改待核验存储卡售后事项")
    @PutMapping("/orders/{id}/after-sales/{caseId}") @RequiresPermission("storage-card:after-sale")
    @Auditable(module = "存储卡", action = "修改售后事项", target = "#id", detail = "'仅修改待核验售后描述与运单'")
    public Result<StorageCardAfterSaleVO> updateAfterSale(@PathVariable Long id, @PathVariable Long caseId,
                                                          @Valid @RequestBody StorageCardAfterSaleSaveDTO dto) {
        return Result.ok(service.updateAfterSale(id, caseId, dto));
    }

    @ApiOperation("登记或修改存储卡整单退货险运单")
    @PutMapping("/orders/{id}/insured-return") @RequiresPermission("storage-card:after-sale")
    @Auditable(module = "存储卡", action = "登记整单退货", target = "#id", detail = "'退货险包邮，台账仅计原寄出运费'")
    public Result<StorageCardAfterSaleVO> registerInsuredReturn(@PathVariable Long id,
            @Valid @RequestBody StorageCardInsuredReturnDTO dto) {
        return Result.ok(service.registerInsuredReturn(id, dto));
    }

    @ApiOperation("管理员逻辑删除存储卡订单")
    @DeleteMapping("/orders/{id}") @RequiresPermission("storage-card:delete")
    @Auditable(module = "存储卡", action = "删除销售订单", target = "#id", detail = "'逻辑删除存储卡台账；保留历史财务记录'")
    public Result<Void> delete(@PathVariable Long id, HttpServletResponse response) {
        if (!SecurityUtils.isAdmin()) return forbidden(response, "仅管理员可删除存储卡订单");
        service.delete(id); return Result.ok();
    }

    @ApiOperation("管理员恢复存储卡订单")
    @PostMapping("/orders/{id}/restore") @RequiresPermission("storage-card:delete")
    @Auditable(module = "存储卡", action = "恢复销售订单", target = "#id", detail = "'恢复原存储卡台账记录'")
    public Result<Void> restore(@PathVariable Long id, HttpServletResponse response) {
        if (!SecurityUtils.isAdmin()) return forbidden(response, "仅管理员可恢复存储卡订单");
        service.restore(id); return Result.ok();
    }

    private static <T> Result<T> forbidden(HttpServletResponse response, String message) {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        Result<T> result = new Result<>(); result.setCode(403); result.setMsg(message); return result;
    }
}
