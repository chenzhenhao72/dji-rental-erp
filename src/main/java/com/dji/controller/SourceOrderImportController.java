package com.dji.controller;

import com.dji.common.RequiresAnyPermission;
import com.dji.common.Result;
import com.dji.common.dto.sourceorder.SourceOrderImportConfirmRequest;
import com.dji.common.dto.sourceorder.SourceOrderImportPreviewRequest;
import com.dji.service.SourceOrderImportCoordinatorService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 人工协调卖家订单与闲管家订单快照，确认后才创建或关联租赁订单。 */
@Api(tags = "来源订单人工转入")
@RestController
@RequestMapping("/api/source-order/import")
@RequiredArgsConstructor
public class SourceOrderImportController {
    private final SourceOrderImportCoordinatorService coordinatorService;

    @ApiOperation("预览来源订单转入及字段差异")
    @PostMapping("/preview")
    @RequiresAnyPermission({"xianyu:seller:sync", "xianguanjia:order:manage"})
    public Result<Map<String, Object>> preview(@RequestBody SourceOrderImportPreviewRequest request) {
        try {
            return Result.ok(coordinatorService.preview(request));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return Result.fail(e.getMessage());
        }
    }

    @ApiOperation("按免押商户查询可关联的牛牛订单（未绑定牛牛账号时返回空候选）")
    @GetMapping("/niuniu-options")
    @RequiresAnyPermission({"xianyu:seller:sync", "xianguanjia:order:manage"})
    public Result<Map<String, Object>> niuniuOptions(@RequestParam Long depositPlatformMerchantId,
                                                      @RequestParam(required = false) String customerName,
                                                      @RequestParam(required = false) String customerMobile,
                                                      @RequestParam(required = false) String startDate,
                                                      @RequestParam(required = false) String endDate,
                                                      @RequestParam(required = false) String keyword) {
        try { return Result.ok(coordinatorService.niuniuOptions(depositPlatformMerchantId, customerName, customerMobile, startDate, endDate, keyword)); }
        catch (IllegalArgumentException | IllegalStateException e) { return Result.fail(e.getMessage()); }
    }

    @ApiOperation("确认来源订单转入或关联")
    @PostMapping("/confirm")
    @RequiresAnyPermission({"xianyu:seller:sync", "xianguanjia:order:manage"})
    public Result<Map<String, Object>> confirm(@RequestBody SourceOrderImportConfirmRequest request) {
        try {
            return Result.ok(coordinatorService.confirm(request));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return Result.fail(e.getMessage());
        }
    }
}
