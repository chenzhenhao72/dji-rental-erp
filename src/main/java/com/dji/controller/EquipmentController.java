package com.dji.controller;

import com.dji.common.*;
import com.dji.common.dto.EquipmentDTO;
import com.dji.common.dto.EquipmentSaleRequest;
import com.dji.common.dto.EquipmentSaleSettlementRequest;
import com.dji.common.dto.EquipmentRecommendationRequest;
import com.dji.common.vo.EquipmentRecommendationVO;
import com.dji.common.vo.EquipmentSaleVO;
import com.dji.entity.Equipment;
import com.dji.service.EquipmentQrService;
import com.dji.service.EquipmentScheduleBoardService;
import com.dji.service.EquipmentService;
import com.dji.service.EquipmentSaleService;
import com.dji.service.EquipmentRecommendationService;
import com.dji.task.EquipmentStatusSyncTask;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 设备档案管理接口
 */
@Api(tags = "设备档案管理")
@RestController
@RequestMapping("/api/equipment")
@RequiredArgsConstructor
public class EquipmentController {

    private final EquipmentService equipmentService;
    private final EquipmentStatusSyncTask statusSyncTask;
    private final EquipmentScheduleBoardService scheduleBoardService;
    private final EquipmentQrService equipmentQrService;
    private final EquipmentRecommendationService equipmentRecommendationService;
    private final EquipmentSaleService equipmentSaleService;
    @org.springframework.beans.factory.annotation.Autowired
    private com.dji.service.ScheduleDisplacementService scheduleDisplacementService;

    @ApiOperation("取设备二维码标识与扫码链接（没有则补发）")
    @GetMapping("/{id}/qr")
    @RequiresPermission("equipment:query")
    public Result<Map<String, Object>> qrInfo(@PathVariable Long id) {
        String token = equipmentQrService.ensureToken(id);
        Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("token", token);
        data.put("url", equipmentQrService.buildScanUrl(token));
        return Result.ok(data);
    }

    @ApiOperation("设备二维码图片（PNG，打印标签用）")
    @GetMapping(value = "/{id}/qr.png", produces = MediaType.IMAGE_PNG_VALUE)
    @RequiresPermission("equipment:query")
    public ResponseEntity<byte[]> qrPng(@PathVariable Long id,
                                        @RequestParam(required = false, defaultValue = "320") Integer size) {
        String token = equipmentQrService.ensureToken(id);
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_PNG)
                // 标签内容只随 token 变化，允许浏览器缓存，批量打印时少打一堆请求
                .cacheControl(CacheControl.maxAge(java.time.Duration.ofHours(1)).cachePrivate())
                .body(equipmentQrService.renderQrPng(token, size));
    }

    @ApiOperation("员工扫码：设备详情 + 当前订单 + 可执行操作")
    @GetMapping("/scan")
    @RequiresPermission("equipment:query")
    public Result<Map<String, Object>> scan(@RequestParam String token) {
        try {
            return Result.ok(equipmentQrService.staffScan(token));
        } catch (IllegalArgumentException e) {
            return Result.fail(e.getMessage());
        }
    }

    @ApiOperation("按 SN 反查二维码标识（手输 / 扫码枪输入时用）")
    @GetMapping("/qr-by-sn")
    @RequiresPermission("equipment:query")
    public Result<Map<String, Object>> qrBySn(@RequestParam String sn) {
        try {
            String token = equipmentQrService.tokenBySn(sn);
            Map<String, Object> data = new java.util.LinkedHashMap<>();
            data.put("token", token);
            return Result.ok(data);
        } catch (IllegalArgumentException e) {
            return Result.fail(e.getMessage());
        }
    }

    @ApiOperation("分页查询设备")
    @GetMapping("/page")
    @RequiresPermission("equipment:list")
    public Result<PageVO<Equipment>> page(PageDTO dto) {
        return Result.ok(equipmentService.page(dto));
    }

    @ApiOperation("查询所有设备")
    @GetMapping("/list")
    @RequiresPermission("equipment:list")
    public Result<?> list() {
        return Result.ok(equipmentService.list());
    }

    @ApiOperation("设备档期总览（按机型/SN × 日期矩阵）")
    @GetMapping("/schedule-overview")
    @RequiresPermission("equipment:list")
    public Result<Map<String, Object>> scheduleOverview(
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate startDate,
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate endDate,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) String keyword) {
        return Result.ok(scheduleBoardService.getScheduleOverview(startDate, endDate, categoryId, keyword));
    }

    @ApiOperation("空置率与综合定价建议")
    @GetMapping("/vacancy-insights")
    @RequiresPermission("equipment:list")
    public Result<Map<String, Object>> vacancyInsights(
            @RequestParam(required = false, defaultValue = "14") Integer horizonDays,
            @RequestParam(required = false) Long categoryId) {
        // 具体金额仅对有 rental-order:list 的用户返回，见服务内 priceVisible
        return Result.ok(scheduleBoardService.getVacancyInsights(horizonDays, categoryId));
    }

    @ApiOperation("历史表现（激活日起算占用/闲置率，含快递时效）")
    @GetMapping("/history-performance")
    @RequiresPermission("equipment:list")
    public Result<Map<String, Object>> historyPerformance(
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) String keyword) {
        return Result.ok(scheduleBoardService.getHistoryPerformance(categoryId, keyword));
    }

    @ApiOperation("根据ID查询设备")
    @GetMapping("/{id}")
    @RequiresPermission("equipment:query")
    public Result<Equipment> getById(@PathVariable Long id) {
        return Result.ok(equipmentService.getById(id));
    }

    @ApiOperation("新增设备")
    @PostMapping
    @RequiresPermission("equipment:create")
    public Result<Void> add(@Validated(EquipmentDTO.AddValidator.class) @RequestBody EquipmentDTO dto) {
        equipmentService.add(dto);
        return Result.ok();
    }

    @ApiOperation("修改设备")
    @PutMapping
    @RequiresPermission("equipment:update")
    public Result<Void> update(@RequestBody EquipmentDTO dto) {
        equipmentService.update(dto);
        return Result.ok();
    }

    @ApiOperation("删除设备")
    @DeleteMapping("/{id}")
    @RequiresPermission("equipment:delete")
    public Result<Void> delete(@PathVariable Long id) {
        equipmentService.delete(id);
        return Result.ok();
    }

    @ApiOperation("启用/禁用设备")
    @PutMapping("/status/{id}")
    @RequiresPermission("equipment:update")
    public Result<Void> toggleStatus(@PathVariable Long id, @RequestParam String status) {
        equipmentService.toggleStatus(id, status);
        return Result.ok();
    }

    @ApiOperation("分页查询已卖出设备和结算记录")
    @GetMapping("/sales/page")
    @RequiresAnyPermission({"equipment:sell", "equipment:settle"})
    public Result<PageVO<EquipmentSaleVO>> soldEquipmentPage(PageDTO dto) {
        return Result.ok(equipmentSaleService.page(dto));
    }

    @ApiOperation("卖出设备并锁定卖出时购买价格")
    @PostMapping("/{id}/sell")
    @RequiresPermission("equipment:sell")
    public Result<Void> sellEquipment(@PathVariable Long id,
                                      @Validated @RequestBody EquipmentSaleRequest request) {
        equipmentSaleService.sell(id, request.getSalePrice());
        return Result.ok();
    }

    @ApiOperation("结算设备卖出款")
    @PutMapping("/sales/{id}/settle")
    @RequiresPermission("equipment:settle")
    public Result<Void> settleEquipmentSale(@PathVariable Long id,
                                            @Validated @RequestBody EquipmentSaleSettlementRequest request) {
        equipmentSaleService.settle(id, request.getSettlementDate(), request.getSettlementNote());
        return Result.ok();
    }

    @ApiOperation("查询设备可用性（带可用标识，订单表单用）")
    @GetMapping("/availability")
    @RequiresPermission("equipment:list")
    public Result<List<Map<String, Object>>> getAvailability(
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate startDate,
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate endDate,
            @RequestParam(required = false) Long excludeOrderId) {
        return Result.ok(equipmentService.getAvailability(startDate, endDate, excludeOrderId));
    }

    @org.springframework.beans.factory.annotation.Autowired
    private com.dji.service.SchedulePlacementService schedulePlacementService;

    @ApiOperation("新建订单联合排机只读预览")
    @PostMapping("/placement-plan/preview")
    @RequiresPermission("rental-order:create")
    public Result<com.dji.common.vo.SchedulePlacementPreviewVO> placementPreview(
            @Validated @RequestBody com.dji.common.dto.SchedulePlacementDraftDTO draft) {
        return Result.ok(schedulePlacementService.preview(draft));
    }

    @ApiOperation("按租期、物流时效与集中收益推荐设备")
    @PostMapping("/recommendation")
    @RequiresPermission("equipment:list")
    public Result<EquipmentRecommendationVO> recommendation(
            @Validated @RequestBody EquipmentRecommendationRequest request) {
        EquipmentRecommendationVO result=equipmentRecommendationService.recommend(request);
        result.setDisplacementPlans(scheduleDisplacementService.discover(request));
        return Result.ok(result);
    }

    @ApiOperation("手动同步设备状态（根据订单时效自动更新RENTED/AVAILABLE）")
    @PostMapping("/sync-status")
    @RequiresPermission("equipment:update")
    public Result<Void> syncStatus() {
        statusSyncTask.syncEquipmentStatus();
        return Result.ok();
    }
}
