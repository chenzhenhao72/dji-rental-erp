package com.dji.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.dji.common.PageVO;
import com.dji.common.RequiresPermission;
import com.dji.common.Result;
import com.dji.common.dto.xianyu.seller.NormalizedSoldOrder;
import com.dji.common.dto.xianyu.seller.SellerCookieUpdateRequest;
import com.dji.common.dto.xianyu.seller.SellerOrderSyncToRentalRequest;
import com.dji.common.dto.sourceorder.SourceOrderImportItemDTO;
import com.dji.common.dto.sourceorder.SourceOrderImportPreviewRequest;
import com.dji.common.dto.xianyu.seller.SoldOrderDetailResponse;
import com.dji.common.dto.xianyu.seller.SoldOrderListResponse;
import com.dji.config.XianyuSellerProperties;
import com.dji.entity.XianyuSellerOrder;
import com.dji.entity.XianyuSellerAccount;
import com.dji.repository.XianyuSellerAccountRepository;
import com.dji.repository.XianyuSellerOrderRepository;
import com.dji.service.XianyuOrderIngestService;
import com.dji.service.XianyuSellerAccountService;
import com.dji.service.SourceOrderImportCoordinatorService;
import com.dji.service.XianyuSellerMtopClient;
import com.dji.service.XianyuSellerOrderService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 闲鱼卖家中心订单管理接口（只读拉取闲鱼侧数据；仅本地快照表可写）。
 */
@Api(tags = "闲鱼卖家订单")
@RestController
@RequestMapping("/api/xianyu/seller")
@RequiredArgsConstructor
@Slf4j
public class XianyuSellerController {
    @org.springframework.beans.factory.annotation.Autowired
    private com.dji.service.benefit.RentalBenefitService rentalBenefitService;

    private final XianyuSellerOrderService sellerOrderService;
    private final XianyuSellerMtopClient mtopClient;
    private final XianyuSellerProperties properties;
    private final XianyuSellerOrderRepository sellerOrderRepository;
    private final XianyuSellerAccountRepository sellerAccountRepository;
    private final XianyuSellerAccountService sellerAccountService;
    private final XianyuOrderIngestService orderIngestService;
    private final SourceOrderImportCoordinatorService sourceOrderImportCoordinatorService;

    @ApiOperation("更新卖家中心 Cookie（写入 Redis，免重启；敏感信息不落日志）")
    @PostMapping("/cookie")
    @RequiresPermission("xianyu:seller:cookie")
    @Deprecated
    public Result<Map<String, Object>> updateCookie(@RequestBody SellerCookieUpdateRequest request) {
        return Result.fail("旧版全局 Cookie 入口已停用，请在闲鱼账号管理中更新指定账号 Cookie");
    }

    @ApiOperation("查询卖家订单列表（只读，直连闲鱼卖家中心 Mtop）")
    @GetMapping("/order/list")
    @RequiresPermission("xianyu:seller:orderList")
    public Result<SoldOrderListResponse> orderList(
            @RequestParam(defaultValue = "1") int pageNumber,
            @RequestParam(defaultValue = "ALL") String queryCode,
            @RequestParam(required = false) Integer rowsPerPage,
            @RequestParam Long accountId) {
        XianyuSellerAccount account = requireEnabledAccount(accountId);
        return Result.ok(sellerOrderService.getRelevantSoldOrders(
                account, pageNumber, queryCode, rowsPerPage, null, null));
    }

    @ApiOperation("查询卖家订单详情（只读）")
    @GetMapping("/order/detail")
    @RequiresPermission("xianyu:seller:orderDetail")
    public Result<SoldOrderDetailResponse> orderDetail(@RequestParam String tid, @RequestParam Long accountId) {
        SoldOrderDetailResponse detail = sellerOrderService.getSoldOrderDetail(requireEnabledAccount(accountId), tid);
        NormalizedSoldOrder normalized = sellerOrderService.normalizeSoldOrderDetail(detail, detail.getRaw());
        detail.setPaidAmount(normalized.getAmount());
        detail.setRentalAmount(normalized.getRentalAmount());
        detail.setShippingFee(normalized.getShippingFee());
        detail.setAmountBreakdownStatus(normalized.getAmountBreakdownStatus());
        detail.setAmountBreakdownMessage(normalized.getAmountBreakdownMessage());
        return Result.ok(detail);
    }

    @ApiOperation("标准化查看卖家订单（纯转换，不请求网络）")
    @PostMapping("/order/normalize")
    @RequiresPermission("xianyu:seller:orderList")
    public Result<NormalizedSoldOrder> normalize(@RequestParam String tid, @RequestParam Long accountId) {
        SoldOrderDetailResponse detail = sellerOrderService.getSoldOrderDetail(requireEnabledAccount(accountId), tid);
        return Result.ok(sellerOrderService.normalizeSoldOrderDetail(detail, detail.getRaw()));
    }

    @ApiOperation("手动触发卖家订单同步（只读闲鱼侧，幂等写本地快照表）")
    @PostMapping("/order/sync")
    @RequiresPermission("xianyu:seller:sync")
    @Deprecated
    public Result<Map<String, Object>> sync() {
        return Result.fail("旧版全局同步入口已停用，请同步指定账号或同步全部启用账号");
    }

    @ApiOperation("同步指定卖家账号的一笔订单到本地快照，不创建租赁订单")
    @PostMapping("/account/{accountId}/order/{orderId}/sync")
    @RequiresPermission("xianyu:seller:sync")
    public Result<Map<String, Object>> syncOrder(@PathVariable Long accountId, @PathVariable String orderId) {
        try {
            return Result.ok(sellerAccountService.syncOrder(accountId, orderId));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return Result.fail(e.getMessage());
        }
    }

    @ApiOperation("预览勾选的卖家订单转入租赁订单；确认请调用来源订单确认接口")
    @PostMapping("/order/sync-to-rental")
    @RequiresPermission("xianyu:seller:sync")
    public Result<Map<String, Object>> syncToRental(@RequestBody SellerOrderSyncToRentalRequest request) {
        if (request == null || request.isSyncAll()) return Result.fail("仅支持勾选指定订单转入，不支持全部转入");
        List<String> orderIds = request.getOrderIds();
        if (orderIds == null || orderIds.isEmpty()) return Result.fail("请选择需要转入的订单");
        java.util.List<XianyuSellerOrder> snapshots = sellerOrderRepository.selectList(
                new LambdaQueryWrapper<XianyuSellerOrder>().in(XianyuSellerOrder::getOrderId, orderIds));
        SourceOrderImportPreviewRequest preview = new SourceOrderImportPreviewRequest();
        java.util.List<SourceOrderImportItemDTO> items = new java.util.ArrayList<>();
        for (XianyuSellerOrder snapshot : snapshots) { SourceOrderImportItemDTO item = new SourceOrderImportItemDTO(); item.setSourceType(SourceOrderImportCoordinatorService.SELLER); item.setSnapshotId(snapshot.getId()); items.add(item); }
        preview.setItems(items);
        try { return Result.ok(sourceOrderImportCoordinatorService.preview(preview)); }
        catch (IllegalArgumentException | IllegalStateException e) { return Result.fail(e.getMessage()); }
    }

    @ApiOperation("分页查询本地已同步卖家订单")
    @GetMapping("/orders")
    @RequiresPermission("xianyu:seller:list")
    public Result<PageVO<XianyuSellerOrder>> localOrders(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "20") long size,
            @RequestParam(required = false) String orderId,
            @RequestParam(required = false) String orderStatus,
            @RequestParam(required = false) Long accountId,
            @RequestParam(required = false) String linkStatus,
            @RequestParam(required = false) String businessType) {
        long pageSize = Math.min(Math.max(size, 1), 100);
        Page<XianyuSellerOrder> page = new Page<>(Math.max(current, 1), pageSize);
        Boolean linked = parseRentalLinked(linkStatus);
        LambdaQueryWrapper<XianyuSellerOrder> wrapper = new LambdaQueryWrapper<XianyuSellerOrder>()
                .eq(StringUtils.hasText(orderId), XianyuSellerOrder::getOrderId, orderId)
                .eq(StringUtils.hasText(businessType), XianyuSellerOrder::getBusinessType, businessType)
                .eq(StringUtils.hasText(orderStatus), XianyuSellerOrder::getOrderStatus, orderStatus)
                .eq(accountId != null, XianyuSellerOrder::getAccountId, accountId)

                // 与闲鱼实时列表一致，优先展示订单创建时间最新的记录；同步时间只反映
                // 本地写入时机，按它排序会把旧订单排在实时订单之前。
                .orderByDesc(XianyuSellerOrder::getOrderCreateTime);
        if(linked!=null) {
            // Benefit links are independent from the legacy main-rental snapshot relation.
            String relation="EXISTS (SELECT 1 FROM rental_order_benefit b WHERE b.source_snapshot_id=xianyu_seller_order.id AND b.delete_status=0 AND b.rental_order_id IS NOT NULL)";
            wrapper.apply(Boolean.TRUE.equals(linked)?"(rental_order_id IS NOT NULL OR "+relation+")":"(rental_order_id IS NULL AND NOT "+relation+")");
        }
        Page<XianyuSellerOrder> result = sellerOrderRepository.selectPage(page, wrapper);
        if (rentalBenefitService != null) rentalBenefitService.annotate(result.getRecords());
        return Result.ok(PageVO.of(result));
    }

    static Boolean parseRentalLinked(String linkStatus) {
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

    @ApiOperation("查询卖家同步模块状态")
    @GetMapping("/status")
    @RequiresPermission("xianyu:seller:list")
    public Result<Map<String, Object>> status() {
        Map<String, Object> out = new HashMap<>();
        out.put("enabled", properties.isEnabled());
        out.put("syncEnabled", properties.isSyncEnabled());
        out.put("syncCron", properties.getSyncCron());
        out.put("cookieConfigured", mtopClient.isCookieConfigured());
        out.put("maxPages", properties.getMaxPages());
        out.put("maxOrders", properties.getMaxOrders());
        out.put("rowsPerPage", properties.getRowsPerPage());
        out.put("defaultQueryCode", properties.getDefaultQueryCode());
        return Result.ok(out);
    }

    private XianyuSellerAccount requireEnabledAccount(Long accountId) {
        XianyuSellerAccount account = accountId != null ? sellerAccountRepository.selectById(accountId) : null;
        if (account == null || Boolean.TRUE.equals(account.getDeleteStatus())) {
            throw new IllegalArgumentException("闲鱼卖家账号不存在");
        }
        if (!Boolean.TRUE.equals(account.getEnabled())) {
            throw new IllegalArgumentException("闲鱼卖家账号未启用");
        }
        return account;
    }
}
