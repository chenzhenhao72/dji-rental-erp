package com.dji.controller;

import com.dji.common.Auditable;
import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.common.dto.storagecard.StorageCardAfterSaleVerifyDTO;
import com.dji.common.dto.storagecard.StorageCardFinanceConfirmDTO;
import com.dji.common.vo.storagecard.StorageCardFinanceVO;
import com.dji.common.vo.storagecard.StorageCardSummaryVO;
import com.dji.security.SecurityUtils;
import com.dji.service.storagecard.StorageCardFinanceService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;
import javax.servlet.http.HttpServletResponse;
import javax.validation.Valid;
import java.time.LocalDate;
import java.util.List;

@Api(tags = "存储卡财务核算")
@RestController
@RequestMapping("/api/storage-card")
@RequiredArgsConstructor
public class StorageCardFinanceController {
    private final StorageCardFinanceService service;

    @ApiOperation("查询存储卡成本与利润")
    @GetMapping("/orders/{id}/finance") @RequiresPermission("storage-card:finance")
    public Result<StorageCardFinanceVO> finance(@PathVariable Long id, HttpServletResponse response) {
        if (!isAdmin("storage-card:finance")) return forbidden(response);
        return Result.ok(service.finance(id));
    }

    @ApiOperation("管理员确认存储卡成本核算")
    @PutMapping("/orders/{id}/finance") @RequiresPermission("storage-card:finance-update")
    @Auditable(module = "存储卡财务", action = "确认订单核算", target = "#id", detail = "'核算依据及金额保存在管理员专用核算历史；公共日志不记录财务数值'")
    public Result<StorageCardFinanceVO> confirmFinance(@PathVariable Long id, @Valid @RequestBody StorageCardFinanceConfirmDTO dto,
                                                       HttpServletResponse response) {
        if (!isAdmin("storage-card:finance-update")) return forbidden(response);
        return Result.ok(service.confirmFinance(id, dto));
    }

    @ApiOperation("管理员核验存储卡售后金额")
    @PutMapping("/orders/{id}/after-sales/{caseId}/verification") @RequiresPermission("storage-card:finance-update")
    @Auditable(module = "存储卡财务", action = "核验售后金额", target = "#id", detail = "'售后核验金额仅保存在管理员专用核算历史'")
    public Result<StorageCardFinanceVO> verifyAfterSale(@PathVariable Long id, @PathVariable Long caseId,
                                                        @Valid @RequestBody StorageCardAfterSaleVerifyDTO dto,
                                                        HttpServletResponse response) {
        if (!isAdmin("storage-card:finance-update")) return forbidden(response);
        return Result.ok(service.verifyAfterSale(id, caseId, dto));
    }

    @ApiOperation("管理员查询存储卡独立汇总")
    @GetMapping("/summary") @RequiresPermission("storage-card:finance")
    public Result<StorageCardSummaryVO> summary(@RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate startDate,
                                               @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate endDate,
                                               @RequestParam(required = false) Long platformMerchantId,
                                               @RequestParam(required = false) Long creatorUserId,
                                               @RequestParam(required = false) List<Long> orderIds,
                                               HttpServletResponse response) {
        if (!isAdmin("storage-card:finance")) return forbidden(response);
        return Result.ok(service.summary(startDate, endDate, platformMerchantId, creatorUserId, orderIds));
    }

    private boolean isAdmin(String permission) { return SecurityUtils.isAdmin() && SecurityUtils.hasPermission(permission); }
    private static <T> Result<T> forbidden(HttpServletResponse response) {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        Result<T> result = new Result<>(); result.setCode(403); result.setMsg("仅管理员可查看或修改成本与利润"); return result;
    }
}
