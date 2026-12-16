package com.dji.controller;

import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.service.OperationMetricsService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Slf4j
@Api(tags = "运维监控")
@RestController
@RequestMapping("/api/monitor")
@RequiredArgsConstructor
public class MonitorController {

    private final OperationMetricsService operationMetricsService;

    @ApiOperation("监控总览（接口/任务/慢SQL/告警）")
    @GetMapping("/overview")
    @RequiresPermission("monitor:view")
    public Result<Map<String, Object>> overview() {
        return Result.ok(operationMetricsService.getOverview());
    }

    @ApiOperation("接口指标 Top N")
    @GetMapping("/apis")
    @RequiresPermission("monitor:view")
    public Result<List<OperationMetricsService.ApiMetric>> apis(@RequestParam(defaultValue = "20") int top) {
        return Result.ok(operationMetricsService.getApiMetrics(top));
    }

    @ApiOperation("后台任务指标")
    @GetMapping("/tasks")
    @RequiresPermission("monitor:view")
    public Result<List<OperationMetricsService.TaskMetric>> tasks() {
        return Result.ok(operationMetricsService.getTaskMetrics());
    }

    @ApiOperation("慢 SQL Top20")
    @GetMapping("/slow-sql")
    @RequiresPermission("monitor:view")
    public Result<List<OperationMetricsService.SlowSqlRecord>> slowSql() {
        return Result.ok(operationMetricsService.getSlowSqlTop20());
    }

    @ApiOperation("监控告警列表")
    @GetMapping("/alerts")
    @RequiresPermission("monitor:view")
    public Result<List<OperationMetricsService.AlertRecord>> alerts(@RequestParam(defaultValue = "100") int top) {
        return Result.ok(operationMetricsService.getAlerts(top));
    }

    @ApiOperation("导出监控快照")
    @GetMapping("/export")
    @RequiresPermission("monitor:view")
    public void export(@RequestParam(defaultValue = "all") String type,
                       @RequestParam(defaultValue = "csv") String format,
                       HttpServletResponse response) throws IOException {
        byte[] content = operationMetricsService.exportSnapshotCsv(type);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("text/csv;charset=UTF-8");
        String fileName = URLEncoder.encode("monitor-snapshot-" + type, "UTF-8")
                .replace("+", "") + ".csv";
        if ("excel".equalsIgnoreCase(format) || "xlsx".equalsIgnoreCase(format)) {
            response.setContentType("application/vnd.ms-excel;charset=UTF-8");
            fileName = URLEncoder.encode("monitor-snapshot-" + type + ".xlsx", "UTF-8").replace("+", "");
        } else {
            fileName = URLEncoder.encode("monitor-snapshot-" + type + ".csv", "UTF-8").replace("+", "");
        }
        response.setHeader("Content-Disposition", "attachment; filename=" + fileName);
        response.getOutputStream().write(content);
        response.getOutputStream().flush();
    }
}
