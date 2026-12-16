package com.dji.controller;

import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.service.DashboardService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.Map;

/**
 * 工作台仪表盘接口 — 纯控制器，业务逻辑见 {@link DashboardService}。
 */
@Api(tags="工作台")
@RestController
@RequestMapping("/api/dashboard")
@RequiredArgsConstructor
public class DashboardController {

    private final DashboardService dashboardService;

    @ApiOperation("获取统计概览")
    @GetMapping("/stats")
    @RequiresPermission("dashboard:list")
    public Result<Map<String, Object>> getStats() {
        return Result.ok(dashboardService.getStats());
    }

    @ApiOperation("获取最近订单")
    @GetMapping("/recent-orders")
    @RequiresPermission("dashboard:list")
    public Result<Map<String, Object>> getRecentOrders(
            @RequestParam(defaultValue = "1") int current,
            @RequestParam(defaultValue = "5") int size) {
        return Result.ok(dashboardService.getRecentOrders(current, size));
    }

    @ApiOperation("获取营收图表")
    @GetMapping("/revenue-chart")
    @RequiresPermission("dashboard:list")
    public Result<Map<String, Object>> getRevenueChart(
            @RequestParam(required = false) String range,
            @RequestParam(required = false) String startDate,
            @RequestParam(required = false) String endDate) {
        LocalDate start = (startDate != null && !startDate.isEmpty()) ? LocalDate.parse(startDate) : null;
        LocalDate end   = (endDate   != null && !endDate.isEmpty())   ? LocalDate.parse(endDate)   : null;
        return Result.ok(dashboardService.getRevenueChart(start, end));
    }
}
