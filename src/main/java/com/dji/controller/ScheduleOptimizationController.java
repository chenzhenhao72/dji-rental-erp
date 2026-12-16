package com.dji.controller;

import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.common.dto.ScheduleOptimizationApplyDTO;
import com.dji.service.ScheduleOptimizationCoordinator;
import com.dji.service.ScheduleOptimizationService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.Collections;
import java.util.List;
import java.util.Map;

@Api(tags = "排机优化")
@RestController
@RequestMapping("/api/equipment/schedule-optimizations")
@RequiredArgsConstructor
public class ScheduleOptimizationController {
    private final ScheduleOptimizationService service;
    private final ScheduleOptimizationCoordinator coordinator;
    private final com.dji.service.ScheduleDisplacementService displacement;
    private final com.dji.service.ScheduleOptimizationRollbackService rollbackService;
    @PostMapping("/{id}/rollback")
    @RequiresPermission("equipment:update")
    public Result<Map<String,Object>> rollback(@PathVariable Long id){return Result.ok(rollbackService.rollback(id));}

    @PostMapping("/displacement/preview")
    @RequiresPermission("rental-order:update")
    public Result<Map<String,Object>> displacementPreview(@Validated @RequestBody com.dji.common.dto.ScheduleDisplacementDTO dto){return Result.ok(displacement.preview(dto));}
    @PostMapping("/displacement/apply")
    @RequiresPermission("rental-order:update")
    public Result<Map<String,Object>> displacementApply(@Validated @RequestBody com.dji.common.dto.ScheduleDisplacementDTO dto){return Result.ok(displacement.apply(dto));}

    @GetMapping
    @ApiOperation("建议清单")
    @RequiresPermission("equipment:list")
    public Result<List<Map<String, Object>>> list(@RequestParam(required = false) String status,
                                                  @RequestParam(required = false) String type) {
        return Result.ok(service.list(status, type));
    }

    @GetMapping("/unread-summary")
    @ApiOperation("待处理数量与一次性提醒摘要")
    @RequiresPermission("equipment:list")
    public Result<Map<String, Object>> summary() { return Result.ok(service.unreadSummary()); }

    @PostMapping("/notified")
    @RequiresPermission("equipment:list")
    public Result<Void> notified(@RequestBody IdsDTO dto) {
        service.markNotified(dto == null ? Collections.emptyList() : dto.getIds());
        return Result.ok();
    }

    @GetMapping("/{id}/preview")
    @RequiresPermission("rental-order:update")
    public Result<Map<String, Object>> preview(@PathVariable Long id,
                                               @RequestParam(required = false) Long equipmentId) {
        return Result.ok(service.preview(id, equipmentId));
    }

    @PostMapping("/{id}/apply")
    @RequiresPermission("rental-order:update")
    public Result<Map<String, Object>> apply(@PathVariable Long id,
                                             @Validated @RequestBody ScheduleOptimizationApplyDTO dto) {
        return Result.ok(service.apply(id, dto));
    }

    @PostMapping("/{id}/ignore")
    @RequiresPermission("equipment:list")
    public Result<Void> ignore(@PathVariable Long id) { service.ignore(id); return Result.ok(); }

    @PostMapping("/rescan")
    @RequiresPermission("equipment:update")
    public Result<Map<String, Object>> rescan() { return Result.ok(coordinator.runLocked()); }

    @Data
    public static class IdsDTO { private List<Long> ids; }
}
