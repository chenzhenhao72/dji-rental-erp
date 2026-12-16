package com.dji.controller;

import com.dji.common.Auditable;
import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.common.dto.sf.SfAddressDTO;
import com.dji.common.dto.sf.SfShipmentCreateDTO;
import com.dji.common.vo.sf.SfShipmentOptionsVO;
import com.dji.common.vo.sf.SfShipmentVO;
import com.dji.common.vo.sf.SfWaybillFeeQueryVO;
import com.dji.entity.SfSenderAddress;
import com.dji.service.sf.SfShipmentCoordinator;
import com.dji.service.sf.SfShipmentPersistenceService;
import com.dji.service.sf.SfWaybillFeeSyncPersistence;
import com.dji.service.RegionService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import javax.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Api(tags = "顺丰寄件")
@RestController
@RequestMapping("/api/order")
@RequiredArgsConstructor
public class SfShipmentController {
    @org.springframework.beans.factory.annotation.Autowired
    private com.dji.service.logisticsbill.LogisticsBillService logisticsBillService;
    private final SfShipmentCoordinator coordinator;
    private final SfShipmentPersistenceService persistence;
    private final SfWaybillFeeSyncPersistence feeSyncPersistence;
    private final RegionService regionService;

    @ApiOperation("顺丰下单选项")
    @GetMapping("/{id}/sf-shipment-options")
    @RequiresPermission("rental-order:update")
    public Result<SfShipmentOptionsVO> options(@PathVariable Long id) {
        return Result.ok(persistence.getOptions(id, coordinator.isShipmentEnabled(), coordinator.isSandbox()));
    }

    @ApiOperation("顺丰寄件可用省份")
    @GetMapping("/{id}/sf-regions/provinces")
    @RequiresPermission("rental-order:update")
    public Result<List<Map<String, Object>>> provinces(@PathVariable Long id) {
        persistence.requireAccessibleOrder(id);
        return Result.ok(regionService.getProvinces(null));
    }

    @ApiOperation("顺丰寄件可用城市")
    @GetMapping("/{id}/sf-regions/cities")
    @RequiresPermission("rental-order:update")
    public Result<List<Map<String, Object>>> cities(@PathVariable Long id, @RequestParam Integer provId) {
        persistence.requireAccessibleOrder(id);
        return Result.ok(regionService.getCities(provId, null));
    }

    @ApiOperation("顺丰寄件可用区县")
    @GetMapping("/{id}/sf-regions/areas")
    @RequiresPermission("rental-order:update")
    public Result<List<Map<String, Object>>> areas(@PathVariable Long id, @RequestParam Integer cityId) {
        persistence.requireAccessibleOrder(id);
        return Result.ok(regionService.getAreas(cityId, null));
    }

    @ApiOperation("保存订单所属用户的默认寄件地址")
    @PutMapping("/{id}/sf-sender-default")
    @RequiresPermission("rental-order:update")
    @Auditable(module = "顺丰寄件", action = "保存默认寄件地址", target = "#id", detail = "'更新结构化寄件地址'")
    public Result<SfSenderAddress> saveSenderDefault(@PathVariable Long id, @Valid @RequestBody SfAddressDTO dto) {
        return Result.ok(persistence.saveSenderDefault(id, dto));
    }

    @ApiOperation("查询顺丰寄件记录")
    @GetMapping("/{id}/sf-shipments")
    @RequiresPermission("rental-order:update")
    public Result<List<SfShipmentVO>> list(@PathVariable Long id) {
        return Result.ok(persistence.listAccessible(id).stream().map(SfShipmentVO::from).collect(Collectors.toList()));
    }

    @ApiOperation("查询顺丰寄件成本补齐状态")
    @GetMapping("/{id}/sf-fee-queries")
    @RequiresPermission("rental-order:list")
    public Result<List<SfWaybillFeeQueryVO>> listFeeQueries(@PathVariable Long id) {
        return Result.ok(feeSyncPersistence.listAccessible(id).stream()
                .map(SfWaybillFeeQueryVO::from).collect(Collectors.toList()));
    }

    @ApiOperation("查询订单关联的物流账单状态")
    @GetMapping("/{id}/logistics-bill-items")
    @RequiresPermission("rental-order:list")
    public Result<List<com.dji.common.vo.logisticsbill.LogisticsBillOrderStatusVO>> listLogisticsBillItems(@PathVariable Long id) {
        persistence.requireAccessibleOrder(id);
        return Result.ok(logisticsBillService.orderStatuses(id));
    }

    @ApiOperation("重试顺丰寄件成本查询")
    @PostMapping("/{id}/sf-fee-queries/retry")
    @RequiresPermission("rental-order:update")
    @Auditable(module = "顺丰费用补齐", action = "人工重试", target = "#id", detail = "'仅重置费用查询队列，不直接修改订单成本'")
    public Result<Integer> retryFeeQuery(@PathVariable Long id) {
        return Result.ok(feeSyncPersistence.retryAccessible(id));
    }

    @ApiOperation("创建顺丰寄件")
    @PostMapping("/{id}/sf-shipments")
    @RequiresPermission("rental-order:update")
    @Auditable(module = "顺丰寄件", action = "创建顺丰寄件", target = "#id", detail = "'单包裹预约上门取件'")
    public Result<SfShipmentVO> create(@PathVariable Long id, @Valid @RequestBody SfShipmentCreateDTO dto) {
        return Result.ok(SfShipmentVO.from(coordinator.create(id, dto)));
    }

    @ApiOperation("取消顺丰寄件")
    @PostMapping("/{id}/sf-shipments/{shipmentId}/cancel")
    @RequiresPermission("rental-order:update")
    @Auditable(module = "顺丰寄件", action = "取消顺丰寄件", target = "#id", detail = "'仅取消顺丰寄件，不取消租赁订单'")
    public Result<SfShipmentVO> cancel(@PathVariable Long id, @PathVariable Long shipmentId) {
        return Result.ok(SfShipmentVO.from(coordinator.cancel(id, shipmentId)));
    }
}
