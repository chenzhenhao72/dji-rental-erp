package com.dji.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.dji.common.PageVO;
import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.common.dto.xianguanjia.XianguanjiaOrderSyncToRentalRequest;
import com.dji.common.dto.sourceorder.SourceOrderImportItemDTO;
import com.dji.common.dto.sourceorder.SourceOrderImportPreviewRequest;
import com.dji.common.dto.xianguanjia.XianguanjiaShipRequest;
import com.dji.entity.XianguanjiaOrder;
import com.dji.repository.XianguanjiaOrderRepository;
import com.dji.service.XianguanjiaOrderSyncService;
import com.dji.service.SourceOrderImportCoordinatorService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 闲管家订单管理接口。
 *
 * <p><b>提醒买家归还 / 验货通过/不通过这两组接口目前没有已确认可用的公开 API</b>
 * （见对接文档第 16/29 节：闲管家公开响应未透传 lease_info，验货走的是闲鱼官方
 * ISV 授权接口，不是闲管家开放平台）。这里按文档建议返回显式 UNSUPPORTED，
 * 不能假装调用成功——避免运营以为提醒/验货已经生效，实际上买家什么都没收到。
 * 等拿到闲鱼官方 ISV 授权、确认真实接口后再替换成真实实现。</p>
 */
@Api(tags = "闲管家订单")
@RestController
@RequestMapping("/api/xianguanjia/order")
@RequiredArgsConstructor
public class XianguanjiaOrderController {

    private final XianguanjiaOrderRepository orderRepository;
    private final XianguanjiaOrderSyncService orderSyncService;
    private final SourceOrderImportCoordinatorService sourceOrderImportCoordinatorService;

    @ApiOperation("分页查询本地已同步闲管家订单")
    @GetMapping
    @RequiresPermission("xianguanjia:order:list")
    public Result<PageVO<XianguanjiaOrder>> list(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "20") long size,
            @RequestParam(required = false) String orderNo,
            @RequestParam(required = false) Integer orderStatus,
            @RequestParam(required = false) Long accountId,
            @RequestParam(required = false) String linkStatus) {
        long pageSize = Math.min(Math.max(size, 1), 100);
        Page<XianguanjiaOrder> page = new Page<>(Math.max(current, 1), pageSize);
        Boolean linked = parseRentalLinked(linkStatus);
        LambdaQueryWrapper<XianguanjiaOrder> wrapper = new LambdaQueryWrapper<XianguanjiaOrder>()
                .eq(StringUtils.hasText(orderNo), XianguanjiaOrder::getOrderNo, orderNo)
                .eq(orderStatus != null, XianguanjiaOrder::getOrderStatus, orderStatus)
                .eq(accountId != null, XianguanjiaOrder::getAccountId, accountId)
                .isNull(Boolean.FALSE.equals(linked), XianguanjiaOrder::getRentalOrderId)
                .isNotNull(Boolean.TRUE.equals(linked), XianguanjiaOrder::getRentalOrderId)
                // lastSyncTime 表示本地落库时机；按它排序会反转闲管家列表。
                // sourceUpdateTime 与闲管家 order/list 默认顺序一致，后两项保证空值/并发写入时稳定分页。
                .orderByDesc(XianguanjiaOrder::getSourceUpdateTime)
                .orderByDesc(XianguanjiaOrder::getOrderTime)
                .orderByDesc(XianguanjiaOrder::getId);
        return Result.ok(PageVO.of(orderRepository.selectPage(page, wrapper)));
    }

    @ApiOperation("预览一笔闲管家订单转入租赁订单；确认请调用来源订单确认接口")
    @PostMapping("/{id}/convert")
    @RequiresPermission("xianguanjia:order:manage")
    public Result<Map<String, Object>> convert(@PathVariable Long id) {
        SourceOrderImportPreviewRequest preview = new SourceOrderImportPreviewRequest();
        SourceOrderImportItemDTO item = new SourceOrderImportItemDTO(); item.setSourceType(SourceOrderImportCoordinatorService.XIANGUANJIA); item.setSnapshotId(id);
        preview.setItems(java.util.Collections.singletonList(item));
        try { return Result.ok(sourceOrderImportCoordinatorService.preview(preview)); }
        catch (IllegalArgumentException | IllegalStateException e) { return Result.fail(e.getMessage()); }
    }

    @ApiOperation("预览勾选的闲管家订单转入租赁订单；确认请调用来源订单确认接口")
    @PostMapping("/sync-to-rental")
    @RequiresPermission("xianguanjia:order:manage")
    public Result<Map<String, Object>> syncToRental(@RequestBody XianguanjiaOrderSyncToRentalRequest request) {
        if (request == null || request.isSyncAll()) return Result.fail("仅支持勾选指定订单转入，不支持全部转入");
        java.util.List<String> orderNos = request.getOrderNos();
        if (orderNos == null || orderNos.isEmpty()) return Result.fail("请选择需要转入的订单");
        java.util.List<XianguanjiaOrder> snapshots = orderRepository.selectList(
                new LambdaQueryWrapper<XianguanjiaOrder>().in(XianguanjiaOrder::getOrderNo, orderNos));
        SourceOrderImportPreviewRequest preview = new SourceOrderImportPreviewRequest();
        java.util.List<SourceOrderImportItemDTO> items = new java.util.ArrayList<>();
        for (XianguanjiaOrder snapshot : snapshots) { SourceOrderImportItemDTO item = new SourceOrderImportItemDTO(); item.setSourceType(SourceOrderImportCoordinatorService.XIANGUANJIA); item.setSnapshotId(snapshot.getId()); items.add(item); }
        preview.setItems(items);
        try { return Result.ok(sourceOrderImportCoordinatorService.preview(preview)); }
        catch (IllegalArgumentException | IllegalStateException e) { return Result.fail(e.getMessage()); }
    }

    @ApiOperation("去程发货（仓库→买家；归还物流不走这个接口，见闲管家类说明）")
    @PostMapping("/{orderNo}/ship")
    @RequiresPermission("xianguanjia:order:manage")
    public Result<Void> ship(@PathVariable String orderNo, @RequestBody XianguanjiaShipRequest request) {
        try {
            orderSyncService.ship(orderNo,
                    request != null ? request.getExpressCode() : null,
                    request != null ? request.getExpressName() : null,
                    request != null ? request.getWaybillNo() : null,
                    request != null ? request.getSenderAddressId() : null);
            return Result.ok();
        } catch (IllegalArgumentException | IllegalStateException e) {
            return Result.fail(e.getMessage());
        }
    }

    @ApiOperation("提醒买家归还（暂无已确认可用的公开接口，显式返回 UNSUPPORTED，见类说明）")
    @PostMapping("/{orderNo}/remind-return")
    @RequiresPermission("xianguanjia:order:manage")
    public Result<String> remindReturn(@PathVariable String orderNo) {
        return Result.fail("UNSUPPORTED：闲管家/闲鱼暂无已确认可用的公开提醒归还接口，"
                + "需人工在闲鱼旺旺/短信联系买家。订单号=" + orderNo);
    }

    @ApiOperation("验货通过（依赖闲鱼官方 ISV 授权，暂未接通，显式返回 UNSUPPORTED，见类说明）")
    @PostMapping("/{orderNo}/inspection/pass")
    @RequiresPermission("xianguanjia:order:manage")
    public Result<String> inspectionPass(@PathVariable String orderNo) {
        return Result.fail("UNSUPPORTED：验货接口依赖闲鱼官方 ISV 授权（alibaba.idle.isv.lease.order.inspection.upload），"
                + "闲管家开放平台未透传，暂未接通。订单号=" + orderNo);
    }

    @ApiOperation("验货不通过/扣费（依赖闲鱼官方 ISV 授权，暂未接通，显式返回 UNSUPPORTED，见类说明）")
    @PostMapping("/{orderNo}/inspection/fail")
    @RequiresPermission("xianguanjia:order:manage")
    public Result<String> inspectionFail(@PathVariable String orderNo) {
        return Result.fail("UNSUPPORTED：验货接口依赖闲鱼官方 ISV 授权（alibaba.idle.isv.lease.order.inspection.upload），"
                + "闲管家开放平台未透传，暂未接通。订单号=" + orderNo);
    }

    private static Boolean parseRentalLinked(String linkStatus) {
        if (!StringUtils.hasText(linkStatus)) {
            return null;
        }
        String normalized = linkStatus.trim();
        if ("UNLINKED".equalsIgnoreCase(normalized)) {
            return Boolean.FALSE;
        }
        if ("LINKED".equalsIgnoreCase(normalized)) {
            return Boolean.TRUE;
        }
        return null;
    }
}
