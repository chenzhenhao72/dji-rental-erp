package com.dji.controller;

import com.dji.common.*;
import com.dji.common.dto.OrderCostBindingDTO;
import com.dji.common.dto.DirectShipDTO;
import com.dji.common.dto.IdCardWaiveDTO;
import com.dji.common.dto.EquipmentRecommendationSelectionDTO;
import com.dji.common.dto.RentalOrderDTO;
import com.dji.common.vo.ProfitDetailVO;
import com.dji.common.vo.NiuniuOrderOptionVO;
import com.dji.common.vo.RentalOrderCompleteResultVO;
import com.dji.entity.RentalOrder;
import com.dji.entity.CancelledOrderCleanupHistory;
import com.dji.service.CancelledOrderCleanupService;
import com.dji.service.NiuniuOrderService;
import com.dji.service.RentalOrderService;
import com.dji.service.RentalOrderCloseoutService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.http.MediaType;
import javax.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.web.bind.annotation.*;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;
import java.util.List;

/**
 * 租赁订单管理接口
 */
@Api(tags = "租赁订单管理")
@RestController
@RequestMapping("/api/order")
@RequiredArgsConstructor
public class RentalOrderController {

    private final RentalOrderService rentalOrderService;
    @org.springframework.beans.factory.annotation.Autowired
    private com.dji.service.DirectShipContextService directShipContextService;
    private final RentalOrderCloseoutService rentalOrderCloseoutService;
    private final NiuniuOrderService niuniuOrderService;
    private final CancelledOrderCleanupService cancelledOrderCleanupService;
    private final com.dji.service.XianguanjiaOrderSyncService xianguanjiaOrderSyncService;

    @org.springframework.beans.factory.annotation.Autowired
    private com.dji.service.SchedulePlacementService schedulePlacementService;

    @ApiOperation("原子创建订单并采用联合排机方案")
    @PostMapping("/with-placement-plan")
    @RequiresPermission("rental-order:create")
    public Result<java.util.Map<String, Object>> createWithPlacement(
            @Validated @RequestBody com.dji.common.dto.SchedulePlacementCreateDTO request) {
        return Result.ok(schedulePlacementService.create(request));
    }

    @ApiOperation("查询该租赁订单可选的闲管家快递公司/发货地址（订单不是闲管家来源时 linked=false）")
    @GetMapping("/{id}/xianguanjia-ship-options")
    @RequiresPermission("rental-order:update")
    public Result<java.util.Map<String, Object>> xianguanjiaShipOptions(@PathVariable Long id) {
        try {
            com.dji.common.vo.XianguanjiaShipOptionsVO options =
                    xianguanjiaOrderSyncService.resolveShipOptionsForRentalOrder(id);
            java.util.Map<String, Object> out = new java.util.LinkedHashMap<>();
            out.put("linked", options != null);
            out.put("companies", options != null ? options.getCompanies() : java.util.Collections.emptyList());
            out.put("addresses", options != null ? options.getAddresses() : java.util.Collections.emptyList());
            return Result.ok(out);
        } catch (IllegalStateException e) {
            return Result.fail(e.getMessage());
        }
    }

    @ApiOperation("分页查询订单")
    @GetMapping("/page")
    @RequiresPermission("rental-order:list")
    public Result<PageVO<RentalOrder>> page(PageDTO dto) {
        return Result.ok(rentalOrderService.page(dto));
    }

    @ApiOperation("查询所有订单")
    @GetMapping("/list")
    @RequiresPermission("rental-order:list")
    public Result<List<RentalOrder>> list() {
        return Result.ok(rentalOrderService.list());
    }

    @ApiOperation("分页查询定时清理的已取消订单历史")
    @GetMapping("/cleanup-history/page")
    @RequiresPermission("rental-order:list")
    public Result<PageVO<CancelledOrderCleanupHistory>> cleanupHistory(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "20") long size,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate deletedStart,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate deletedEnd) {
        return Result.ok(cancelledOrderCleanupService.pageHistory(
                current, size, keyword, deletedStart, deletedEnd));
    }

    @ApiOperation("按免押号、备注或客户资料查询可关联的牛牛订单")
    @GetMapping("/niuniu-options")
    @RequiresPermission("rental-order:list")
    public Result<List<NiuniuOrderOptionVO>> niuniuOptions(
            @RequestParam(required = false) String keyword,
            /** @deprecated compatible alias for older clients. */ @RequestParam(required = false) String customerName,
            @RequestParam(required = false) Long rentalOrderId,
            @RequestParam(required = false) String externalOrderNo) {
        String effectiveKeyword = org.springframework.util.StringUtils.hasText(keyword) ? keyword : customerName;
        return Result.ok(niuniuOrderService.findLinkOptions(effectiveKeyword, rentalOrderId, externalOrderNo));
    }

    /**
     * 查询指定设备的订单（用于租赁日程视图）
     * GET /api/order/equipment/{equipmentId}
     */
    @ApiOperation("根据设备ID查询订单")
    @GetMapping("/equipment/{equipmentId}")
    @RequiresPermission("rental-order:list")
    public Result<List<RentalOrder>> listByEquipment(@PathVariable Long equipmentId) {
        return Result.ok(rentalOrderService.listByEquipmentId(equipmentId));
    }

    @ApiOperation("根据ID查询订单")
    @GetMapping("/{id}")
    @RequiresPermission("rental-order:query")
    public Result<RentalOrder> getById(@PathVariable Long id) {
        return Result.ok(rentalOrderService.getById(id));
    }

    @ApiOperation("新增订单")
    @PostMapping
    @RequiresPermission("rental-order:create")
    public Result<Void> add(@Validated(RentalOrderDTO.AddValidator.class) @RequestBody RentalOrderDTO dto) {
        rentalOrderService.add(dto);
        return Result.ok();
    }

    @ApiOperation("修改订单")
    @PutMapping
    @RequiresPermission("rental-order:update")
    public Result<Void> update(@RequestBody RentalOrderDTO dto) {
        rentalOrderService.update(dto);
        return Result.ok();
    }

    @ApiOperation("独立更新订单成本归属（支持显式清空推广佣金归属）")
    @PutMapping("/{id}/cost-bindings")
    @RequiresPermission("rental-order:update")
    public Result<Void> updateCostBindings(@PathVariable Long id, @RequestBody OrderCostBindingDTO dto) {
        rentalOrderService.updateCostBindings(id, dto);
        return Result.ok();
    }

    @ApiOperation("删除订单")
    @DeleteMapping("/{id}")
    @RequiresPermission("rental-order:delete")
    public Result<Void> delete(@PathVariable Long id) {
        rentalOrderService.delete(id);
        return Result.ok();
    }

    @ApiOperation("取消订单")
    @PutMapping("/cancel/{id}")
    @RequiresPermission("rental-order:update")
    public Result<Void> cancel(@PathVariable Long id) {
        rentalOrderService.cancel(id);
        return Result.ok();
    }

    @ApiOperation("身份证核验免押（人工核验身份证号，把免押方式切到身份证）")
    @PutMapping("/{id}/deposit/id-card")
    @RequiresPermission("rental-order:update")
    public Result<Void> waiveDepositByIdCard(@PathVariable Long id, @RequestBody IdCardWaiveDTO dto) {
        rentalOrderService.waiveDepositByIdCard(id, dto != null ? dto.getIdCardNo() : null);
        return Result.ok();
    }

    @ApiOperation("发货")
    @PutMapping("/send/{id}")
    @RequiresPermission("rental-order:update")
    public Result<Void> send(@PathVariable Long id, @RequestBody RentalOrderDTO dto) {
        rentalOrderService.send(id, dto.getTrackingNoSend(), dto.getSendEstimateDays(), dto.getSendCost(),
                dto.getXianguanjiaExpressCode(), dto.getXianguanjiaExpressName(), dto.getXianguanjiaSenderAddressId());
        return Result.ok();
    }

    @ApiOperation("确认送达")
    @PutMapping("/deliver/{id}")
    @RequiresPermission("rental-order:update")
    public Result<Void> deliver(@PathVariable Long id) {
        rentalOrderService.deliver(id);
        return Result.ok();
    }

    @ApiOperation("确认客户已自提并送达")
    @PutMapping("/self-pickup/{id}")
    @RequiresPermission("rental-order:update")
    public Result<Void> confirmSelfPickup(@PathVariable Long id) {
        rentalOrderService.confirmSelfPickup(id);
        return Result.ok();
    }

    @ApiOperation("确认归还（填退货单号）")
    @PutMapping("/return/{id}")
    @RequiresPermission("rental-order:update")
    public Result<Void> returnOrder(@PathVariable Long id, @RequestBody RentalOrderDTO dto) {
        rentalOrderService.returnOrder(id, dto.getTrackingNoReturn(), dto.getReturnEstimateDays());
        return Result.ok();
    }

    @ApiOperation("查询这台设备上本单之后的下一单（直发时展示下一位租客）")
    @GetMapping("/{id}/next-renter")
    @RequiresPermission("rental-order:list")
    public Result<RentalOrder> nextRenter(@PathVariable Long id) {
        return Result.ok(rentalOrderService.findNextRenterOrder(id));
    }

    @ApiOperation("查询绿色直发计划的排期上下文")
    @GetMapping("/{id}/direct-ship-context")
    @RequiresPermission("rental-order:list")
    public Result<com.dji.common.vo.DirectShipContextVO> directShipContext(
            @PathVariable Long id,
            @RequestParam(required = false) Long planId,
            @RequestParam(required = false) Integer windowDays,
            @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE)
            @RequestParam(required = false) java.time.LocalDate anchorDate) {
        return Result.ok(directShipContextService.getContext(id, planId, windowDays, anchorDate));
    }

    @ApiOperation("租客直发下一单（机器不回仓库，本单不完结、继续等验机）")
    @PostMapping("/{id}/direct-ship")
    @RequiresPermission("rental-order:update")
    public Result<Void> directShip(@PathVariable Long id, @RequestBody DirectShipDTO dto) {
        if (dto == null || dto.getActualShipDate() == null) {
            throw new IllegalArgumentException("请确认实际发出日期");
        }
        if (dto.getExpectedDeliveryDate() == null) {
            throw new IllegalArgumentException("请确认预计送达日期");
        }
        rentalOrderService.directShipToNext(id, dto.getNextOrderId(),
                dto.getDirectShipPlanId(), dto.getTrackingNo(), dto.getSendEstimateDays(),
                dto.getReturnEstimateDays(), dto.getSendCost(), dto.getActualShipDate(), dto.getExpectedDeliveryDate(),
                dto.getXianguanjiaExpressCode(), dto.getXianguanjiaExpressName(), dto.getXianguanjiaSenderAddressId());
        return Result.ok();
    }

    @ApiOperation("完成订单")
    @PutMapping("/complete/{id}")
    @RequiresPermission("rental-order:update")
    public Result<RentalOrderCompleteResultVO> complete(@PathVariable Long id,
                                                        @RequestParam(required = false) Long holderUserId,
                                                        @RequestBody(required = false) RentalOrderDTO dto) {
        Long resolvedHolderUserId = holderUserId != null ? holderUserId : (dto != null ? dto.getHolderUserId() : null);
        return Result.ok(rentalOrderCloseoutService.complete(id, resolvedHolderUserId));
    }

    @ApiOperation("更新订单状态")
    @PutMapping("/status/{id}")
    @RequiresPermission("rental-order:update")
    public Result<Void> updateStatus(@PathVariable Long id, @RequestParam String status,
                                     @RequestBody(required = false) EquipmentRecommendationSelectionDTO selection) {
        rentalOrderService.updateStatus(id, status, selection);
        return Result.ok();
    }

    /**
     * Legacy Axios clients send a null body with a form Content-Type. A DTO body converter
     * rejects that media type even when @RequestBody(required = false). Keep this narrow
     * compatibility route bodyless; JSON selections still use updateStatus above.
     */
    @ApiOperation("更新订单状态（兼容旧版空表单请求）")
    @PutMapping(value = "/status/{id}", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    @RequiresPermission("rental-order:update")
    public Result<Void> updateStatusFromLegacyClient(@PathVariable Long id, @RequestParam String status,
                                                     HttpServletRequest request) throws IOException {
        // Do not silently discard a selection or other payload parsed by FormContentFilter.
        if (request.getContentLengthLong() > 0 || request.getHeader("Transfer-Encoding") != null
                || request.getInputStream().read() != -1 || hasFormBodyParameters(request)) {
            throw new IllegalArgumentException("状态更新表单请求应为空；推荐方案请使用 JSON 提交");
        }
        return updateStatus(id, status, null);
    }

    /** FormContentFilter may have consumed an unknown-length body into request parameters. */
    private boolean hasFormBodyParameters(HttpServletRequest request) throws IOException {
        Map<String, List<String>> query = new LinkedHashMap<>();
        String rawQuery = request.getQueryString();
        if (rawQuery != null && !rawQuery.isEmpty()) {
            for (String pair : rawQuery.split("&")) {
                if (pair.isEmpty()) continue;
                String[] parts = pair.split("=", 2);
                String key = URLDecoder.decode(parts[0], "UTF-8");
                String value = parts.length == 2 ? URLDecoder.decode(parts[1], "UTF-8") : "";
                query.computeIfAbsent(key, ignored -> new ArrayList<>()).add(value);
            }
        }
        Map<String, String[]> parameters = request.getParameterMap();
        if (!query.keySet().equals(parameters.keySet())) return true;
        for (Map.Entry<String, String[]> parameter : parameters.entrySet()) {
            if (!query.get(parameter.getKey()).equals(Arrays.asList(parameter.getValue()))) return true;
        }
        return false;
    }

    @ApiOperation("更新物流单号（不改状态）")
    @PutMapping("/update-tracking/{id}")
    @RequiresPermission("rental-order:update")
    public Result<Void> updateTracking(@PathVariable Long id, @RequestBody RentalOrderDTO dto) {
        rentalOrderService.updateTrackingNo(id, dto.getTrackingNoSend(), dto.getTrackingNoReturn());
        return Result.ok();
    }

    @ApiOperation("获取利润计算明细")
    @GetMapping("/profit-detail/{id}")
    @RequiresPermission("rental-order:list")
    public Result<ProfitDetailVO> getProfitDetail(@PathVariable Long id) {
        return Result.ok(rentalOrderService.getProfitDetail(id));
    }
}
