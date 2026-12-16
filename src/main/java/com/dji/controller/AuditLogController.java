package com.dji.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.entity.AuditLog;
import com.dji.repository.AuditLogRepository;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.*;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.stream.Collectors;

@Api(tags = "操作日志")
@RestController
@RequestMapping("/api/audit-log")
@RequiredArgsConstructor
public class AuditLogController {

    private final AuditLogRepository auditLogRepository;

    @ApiOperation("分页查询操作日志")
    @GetMapping("/page")
    @RequiresPermission("audit-log:list")
    public Result<Map<String, Object>> page(
            @RequestParam(defaultValue = "1") int current,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) String module,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String operatorName,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String startDate,
            @RequestParam(required = false) String endDate) {

        String normalizedKeyword = trimToNull(keyword);
        LocalDate normalizedStartDate;
        LocalDate normalizedEndDate;
        try {
            normalizedStartDate = parseDate(startDate);
            normalizedEndDate = parseDate(endDate);
        } catch (DateTimeParseException e) {
            return Result.fail("日期格式应为 yyyy-MM-dd");
        }
        if (normalizedStartDate != null && normalizedEndDate != null
                && normalizedEndDate.isBefore(normalizedStartDate)) {
            return Result.fail("结束日期不能早于开始日期");
        }

        LambdaQueryWrapper<AuditLog> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(AuditLog::getDeleteStatus, false);
        if (trimToNull(module) != null) wrapper.eq(AuditLog::getModule, module.trim());
        if (trimToNull(action) != null) wrapper.eq(AuditLog::getAction, action.trim());
        if (trimToNull(operatorName) != null) wrapper.like(AuditLog::getOperatorName, operatorName.trim());
        if (normalizedKeyword != null) {
            if (!com.dji.security.SecurityUtils.hasPermission("payroll:view")) {
                wrapper.and(w -> w.ne(AuditLog::getModule, "Payroll").or().isNull(AuditLog::getModule));
            }
            wrapper.and(w -> w.like(AuditLog::getTarget, normalizedKeyword)
                    .or().like(AuditLog::getDetail, normalizedKeyword));
        }
        if (normalizedStartDate != null) {
            wrapper.ge(AuditLog::getCreateTime, normalizedStartDate.atStartOfDay());
        }
        if (normalizedEndDate != null) {
            wrapper.lt(AuditLog::getCreateTime, normalizedEndDate.plusDays(1).atStartOfDay());
        }
        wrapper.orderByDesc(AuditLog::getCreateTime);

        Page<AuditLog> page = new Page<>(current, size);
        Page<AuditLog> result = auditLogRepository.selectPage(page, wrapper);

        Map<String, Object> map = new HashMap<>();
        map.put("records", result.getRecords().stream().map(entry -> {
            if (!"Payroll".equals(entry.getModule()) || com.dji.security.SecurityUtils.hasPermission("payroll:view")) return entry;
            AuditLog redacted = new AuditLog();
            org.springframework.beans.BeanUtils.copyProperties(entry, redacted);
            redacted.setTarget("工资操作");
            redacted.setDetail("{\"endpoint\":\"/api/payroll\",\"redacted\":true}");
            return redacted;
        }).collect(Collectors.toList()));
        map.put("total", result.getTotal());
        return Result.ok(map);
    }

    private static LocalDate parseDate(String value) {
        String normalized = trimToNull(value);
        return normalized == null ? null : LocalDate.parse(normalized);
    }

    private static String trimToNull(String value) {
        if (value == null) return null;
        String normalized = value.trim();
        return normalized.isEmpty() ? null : normalized;
    }

    @ApiOperation("获取筛选选项")
    @GetMapping("/filter-options")
    @RequiresPermission("audit-log:list")
    public Result<Map<String, List<String>>> filterOptions() {
        LambdaQueryWrapper<AuditLog> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(AuditLog::getDeleteStatus, false);
        wrapper.select(AuditLog::getModule);
        wrapper.last("GROUP BY `module` ORDER BY `module`");
        List<AuditLog> modules = auditLogRepository.selectList(wrapper);

        wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(AuditLog::getDeleteStatus, false);
        wrapper.select(AuditLog::getAction);
        wrapper.last("GROUP BY `action` ORDER BY `action`");
        List<AuditLog> actions = auditLogRepository.selectList(wrapper);

        Map<String, List<String>> map = new HashMap<>();
        map.put("modules", modules.stream().map(AuditLog::getModule).filter(Objects::nonNull).collect(Collectors.toList()));
        map.put("actions", actions.stream().map(AuditLog::getAction).filter(Objects::nonNull).collect(Collectors.toList()));
        return Result.ok(map);
    }

    @ApiOperation("获取操作人列表（按分类）")
    @GetMapping("/operators")
    @RequiresPermission("audit-log:list")
    public Result<Map<String, List<String>>> operators() {
        Map<String, List<String>> map = new HashMap<>();
        map.put("active", auditLogRepository.findActiveOperatorNames());
        map.put("deleted", auditLogRepository.findDeletedOperatorNames());
        map.put("all", auditLogRepository.findDistinctOperatorNames());
        return Result.ok(map);
    }
}
