package com.dji.controller;

import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.service.BiAnalyticsService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import javax.servlet.http.HttpServletResponse;

/**
 * 经营分析看板。
 * <p>全部只读；统计口径见 {@link BiAnalyticsService} 的类注释。</p>
 */
@Api(tags = "经营分析")
@RestController
@RequestMapping("/api/bi")
@RequiredArgsConstructor
public class BiController {

    private final BiAnalyticsService biAnalyticsService;

    @ApiOperation("当前累计经营总览，不受区间筛选影响；同时要求 bi:view 与 dashboard:list")
    @GetMapping("/overview")
    @RequiresPermission("bi:view")
    public Result<Map<String, Object>> overview(HttpServletResponse response) {
        try {
            return Result.ok(biAnalyticsService.overview());
        } catch (SecurityException e) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            Result<Map<String, Object>> result = Result.fail("无权限访问");
            result.setCode(403);
            return result;
        }
    }

    @ApiOperation("时间趋势：GMV / 利润 / 订单数 / 客单价；attribution=start 按租期开始日，accrual 按天摊分")
    @GetMapping("/trend")
    @RequiresPermission("bi:view")
    public Result<Map<String, Object>> trend(
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate startDate,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate endDate,
            @RequestParam(required = false, defaultValue = "day") String granularity,
            @RequestParam(required = false, defaultValue = "start") String attribution,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) String platformName,
            @RequestParam(required = false) String promoterName) {
        try {
            return Result.ok(biAnalyticsService.trend(startDate, endDate, granularity, attribution,
                    filter(categoryId, platformName, promoterName)));
        } catch (IllegalArgumentException e) {
            return Result.fail(e.getMessage());
        }
    }

    @ApiOperation("维度下钻：按机型 / 单台设备 / 接单平台 / 推广员")
    @GetMapping("/breakdown")
    @RequiresPermission("bi:view")
    public Result<List<Map<String, Object>>> breakdown(
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate startDate,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate endDate,
            @RequestParam(required = false, defaultValue = "category") String dimension,
            @RequestParam(required = false, defaultValue = "start") String attribution,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) String platformName,
            @RequestParam(required = false) String promoterName) {
        try {
            return Result.ok(biAnalyticsService.breakdown(startDate, endDate, dimension, attribution,
                    filter(categoryId, platformName, promoterName)));
        } catch (IllegalArgumentException e) {
            return Result.fail(e.getMessage());
        }
    }

    @ApiOperation("设备利用率与回本进度")
    @GetMapping("/equipment-roi")
    @RequiresPermission("bi:view")
    public Result<List<Map<String, Object>>> equipmentRoi(
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate startDate,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate endDate,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) String platformName,
            @RequestParam(required = false) String promoterName,
            @RequestParam(required = false, defaultValue = "ALL") String assetStatus) {
        try {
            return Result.ok(biAnalyticsService.equipmentRoi(startDate, endDate,
                    filter(categoryId, platformName, promoterName), assetStatus));
        } catch (IllegalArgumentException e) {
            return Result.fail(e.getMessage());
        }
    }

    @ApiOperation("租期分布与客单价")
    @GetMapping("/rental-profile")
    @RequiresPermission("bi:view")
    public Result<Map<String, Object>> rentalProfile(
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate startDate,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate endDate,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) String platformName,
            @RequestParam(required = false) String promoterName,
            @RequestParam(required = false, defaultValue = "start") String attribution) {
        try {
            return Result.ok(biAnalyticsService.rentalProfile(startDate, endDate,
                    filter(categoryId, platformName, promoterName), attribution));
        } catch (IllegalArgumentException e) {
            return Result.fail(e.getMessage());
        }
    }

    @ApiOperation("客户来源与复购")
    @GetMapping("/customer")
    @RequiresPermission("bi:view")
    public Result<Map<String, Object>> customer(
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate startDate,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate endDate,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) String platformName,
            @RequestParam(required = false) String promoterName,
            @RequestParam(required = false, defaultValue = "start") String attribution) {
        try {
            return Result.ok(biAnalyticsService.customerInsight(startDate, endDate,
                    filter(categoryId, platformName, promoterName), attribution));
        } catch (IllegalArgumentException e) {
            return Result.fail(e.getMessage());
        }
    }

    @ApiOperation("筛选器可选项（机型 / 平台 / 推广员）")
    @GetMapping("/filter-options")
    @RequiresPermission("bi:view")
    public Result<Map<String, Object>> filterOptions() {
        return Result.ok(biAnalyticsService.filterOptions());
    }

    private BiAnalyticsService.BiFilter filter(Long categoryId, String platformName, String promoterName) {
        return new BiAnalyticsService.BiFilter(categoryId, platformName, promoterName);
    }
}
