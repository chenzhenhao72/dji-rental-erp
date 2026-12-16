package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.common.dto.xianyu.XianyuGoods;
import com.dji.common.OrderDateConflict;
import com.dji.common.dto.xianyu.XianyuIngestRequest;
import com.dji.common.dto.xianyu.XianyuOrderDetail;
import com.dji.common.dto.xianyu.XianyuOrderListRequest;
import com.dji.common.dto.xianyu.XianyuOrderListResponse;
import com.dji.common.dto.xianyu.seller.SoldOrderCommonData;
import com.dji.common.dto.xianyu.seller.SoldOrderItem;
import com.dji.common.dto.xianyu.seller.SoldOrderPriceInfo;
import com.dji.config.XianyuSellerProperties;
import com.dji.entity.Equipment;
import com.dji.entity.Category;
import com.dji.entity.DepositPlatform;
import com.dji.entity.DepositPlatformMerchant;
import com.dji.entity.Platform;
import com.dji.entity.PlatformMerchant;
import com.dji.entity.RentalOrder;
import com.dji.entity.XianyuSellerAccount;
import com.dji.entity.XianyuSellerOrder;
import com.dji.repository.CategoryRepository;
import com.dji.repository.EquipmentRepository;
import com.dji.repository.RentalOrderRepository;
import com.dji.repository.XianyuSellerAccountRepository;
import com.dji.repository.XianyuSellerOrderRepository;
import com.dji.service.storagecard.StorageCardOrderService;
import com.dji.entity.StorageCardOrder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 闲鱼已付款订单自动入库。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class XianyuOrderIngestService {

    /** 闲鱼：待发货（已付款） */
    public static final int STATUS_WAIT_SELLER_SHIP = 12;

    private static final Pattern DATE_RANGE = Pattern.compile(
            "(\\d{1,2})[月./-](\\d{1,2}).{0,6}?[~到至\\-—]+\\s*(\\d{1,2})[月./-](\\d{1,2})");
    private static final Pattern DAYS_RE = Pattern.compile("(\\d{1,3})\\s*天");
    private static final Pattern TRADE_STATUS_NAME_RE = Pattern.compile(
            "等待|待付款|待发货|待收货|已付款|已发货|已拍下|已签收|交易消息|交易关闭|修改价格|买家已|你已|我已");

    private final XianyuApiService xianyuApiService;
    private final RentalOrderRepository rentalOrderRepository;
    private final EquipmentRepository equipmentRepository;
    private final CategoryRepository categoryRepository;
    private final EquipmentService equipmentService;
    private final PlatformService platformService;
    private final NotificationService notificationService;
    private final ObjectProvider<XianyuOrderIngestService> selfProvider;
    private final XianyuSellerOrderService sellerOrderService;
    /** Field injection keeps the long-standing explicit constructor stable for isolated unit tests. */
    @Autowired(required = false)
    private XianyuSellerAccountService sellerAccountService;
    /** Agent 快照按店铺名解析来源账号；避免回填单落入全局默认商户。 */
    @Autowired(required = false)
    private XianyuSellerAccountRepository sellerAccountRepository;
    @Autowired(required = false)
    private XianyuAgentShopResolver agentShopResolver;
    /** 闲鱼自动入库使用店铺归属用户在“闲鱼官方免押”下配置的商户。 */
    @Autowired(required = false)
    private DepositPlatformService depositPlatformService;
    @Autowired(required = false)
    private com.dji.service.storagecard.CardSellerSync cardSellerSync;
    /** Agent-owned exact item exclusions; the local file is a server-side mirror only. */
    @Autowired
    private XianyuRentalOrderExclusionStore rentalOrderExclusionStore;
    /** 自动入库只使用无需新建直发计划的设备；生产容器缺失该校验器时应启动失败而非绕过。 */
    @Autowired
    private EquipmentRecommendationService equipmentRecommendationService;
    private final XianyuSellerProperties sellerProperties;
    private final XianyuSellerOrderRepository sellerOrderRepository;

    /** 入库数据源：mtop / third-party / auto（mtop 优先，失败回退） */
    @Value("${xianyu.ingest-source:mtop}")
    private String ingestSource = "mtop";

    @Transactional
    public Map<String, Object> ingest(XianyuIngestRequest req) {
        assertRealtimeAgentSource(req);
        if (req != null && req.getOrderNo() != null && !req.getOrderNo().trim().isEmpty()) {
            return ingestOneByOrderNo(req.getOrderNo().trim(), req);
        }
        return pollRecentPaid();
    }

    /** 定时任务：分页拉取所有待发货订单；入库本身按订单号幂等。 */
    public Map<String, Object> pollRecentPaid() {
        if ("third-party".equalsIgnoreCase(ingestSource)) {
            return pollRecentPaidFromThirdParty();
        }
        if ("auto".equalsIgnoreCase(ingestSource)) {
            try {
                return pollRecentPaidFromMtop();
            } catch (Exception e) {
                log.warn("Mtop 卖家订单拉取失败，回退第三方开放平台: {}", e.getMessage());
                return pollRecentPaidFromThirdParty();
            }
        }
        return pollRecentPaidFromMtop();
    }

    /**
     * 数据源：卖家中心 Mtop 直连（mtop.taobao.idle.trade.merchant.sold.get，queryCode=NOT_SHIP）。
     * 映射为 {@link XianyuOrderDetail} 后复用 {@link #ingestDetail} 幂等入库，不依赖第三方开放平台。
     */
    public Map<String, Object> pollRecentPaidFromMtop() {
        // Directly constructed unit-test fixtures do not have Spring field injection.
        // A running application always injects the account service and uses the
        // authoritative multi-account branch below.
        if (sellerAccountService == null) {
            return pollRecentPaidFromLegacySession();
        }
        // The account table is now authoritative. Pull every enabled account in
        // isolation, persist account-scoped snapshots, then convert all unlinked
        // snapshots to ERP orders. One bad account is reported but does not stop
        // the remaining accounts or the conversion phase.
        Map<String, Object> accountSync = sellerAccountService.syncEnabledAccounts();
        Map<String, Object> rentalSync = syncSellerOrdersToRental(Collections.<String>emptyList(), true);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("created", rentalSync.get("created"));
        out.put("skipped", rentalSync.get("skipped"));
        out.put("failed", rentalSync.get("failed"));
        out.put("failures", rentalSync.get("failures"));
        out.put("accountSync", accountSync);
        out.put("source", "mtop");
        return out;
    }

    private Map<String, Object> pollRecentPaidFromLegacySession() {
        if (!sellerOrderService.isCookieConfigured()) {
            throw new IllegalArgumentException("闲鱼卖家中心 Cookie 未配置");
        }
        int created = 0;
        int skipped = 0;
        List<XianyuSellerOrderService.SoldOrderEntry> entries = sellerOrderService.getAllSoldOrders(
                "NOT_SHIP", sellerProperties.getMaxPages(), sellerProperties.getMaxOrders());
        for (XianyuSellerOrderService.SoldOrderEntry entry : entries) {
            SoldOrderItem item = entry != null ? entry.getItem() : null;
            if (item == null || item.getCommonData() == null
                    || item.getCommonData().getOrderId() == null
                    || item.getCommonData().getOrderId().trim().isEmpty()) {
                skipped++;
                continue;
            }
            Map<String, Object> result = selfProvider.getObject().ingestDetail(toIngestDetail(item), null);
            if (Boolean.TRUE.equals(result != null ? result.get("created") : null)) created++;
            else skipped++;
        }
        Map<String, Object> out = new HashMap<>();
        out.put("created", created);
        out.put("skipped", skipped);
        out.put("source", "mtop");
        return out;
    }

    /** 数据源：open.goofish.pro 第三方开放平台（原有逻辑，未订购付费版时拉不到数据）。 */
    public Map<String, Object> pollRecentPaidFromThirdParty() {
        int created = 0;
        int skipped = 0;
        final int pageSize = 50;
        final int maxPages = 100;
        Set<String> seenOrderNos = new HashSet<>();
        for (int pageNo = 1; pageNo <= maxPages; pageNo++) {
            XianyuOrderListRequest listReq = new XianyuOrderListRequest();
            listReq.setOrderStatus(STATUS_WAIT_SELLER_SHIP);
            listReq.setPageNo(pageNo);
            listReq.setPageSize(pageSize);
            XianyuOrderListResponse resp = xianyuApiService.queryOrderList(listReq);
            XianyuOrderListResponse.Data data = resp.getData();
            List<XianyuOrderDetail> list = data != null ? data.getList() : null;
            if (list == null || list.isEmpty()) break;
            for (XianyuOrderDetail d : list) {
                if (d == null || d.getOrderNo() == null || !seenOrderNos.add(d.getOrderNo())) continue;
                // 通过代理逐单开启独立事务，确保设备悲观锁覆盖“重查档期 + 插入订单”。
                Map<String, Object> r = selfProvider.getObject().ingestDetail(d, null);
                if (Boolean.TRUE.equals(r.get("created"))) created++;
                else skipped++;
            }
            int total = data.getCount() != null ? data.getCount() : 0;
            if (list.size() < pageSize || (total > 0 && pageNo * pageSize >= total)) break;
        }
        Map<String, Object> out = new HashMap<>();
        out.put("created", created);
        out.put("skipped", skipped);
        out.put("source", "third-party");
        return out;
    }

    /**
     * 将 Mtop 卖家订单列表项映射为入库用 {@link XianyuOrderDetail}（金额转分、时间毫秒转秒）。
     */
    static XianyuOrderDetail toIngestDetail(SoldOrderItem item) {
        XianyuOrderDetail d = new XianyuOrderDetail();
        SoldOrderCommonData common = item != null ? item.getCommonData() : null;
        if (common == null) {
            return d;
        }
        d.setOrderNo(common.getOrderId());
        d.setOrderStatus(toOrderStatus(common.getOrderStatus()));
        d.setOrderTime(toEpochSeconds(common.getCreateTime()));
        d.setPayTime(toEpochSeconds(common.getPaySuccessTime()));
        d.setConsignTime(toEpochSeconds(common.getConsignTime()));

        if (item.getBuyerInfoVO() != null) {
            d.setBuyerNick(item.getBuyerInfoVO().getUserNick());
            d.setReceiverName(cleanMasked(item.getBuyerInfoVO().getName()));
            d.setReceiverMobile(cleanMasked(item.getBuyerInfoVO().getPhone()));
            d.setAddress(item.getBuyerInfoVO().getAddress());
        }

        SoldOrderPriceInfo price = item.getPriceVO();
        Long totalFen = price != null ? yuanToFen(price.getTotalPrice()) : null;
        d.setTotalAmount(totalFen);
        if (price != null) {
            Long payFen = yuanToFen(firstNonBlank(
                    price.getConfirmFee(), price.getAuctionPrice(), price.getTotalPrice()));
            d.setPayAmount(payFen != null ? payFen : totalFen);
        }

        XianyuGoods goods = new XianyuGoods();
        if (item.getItemVO() != null) {
            goods.setTitle(item.getItemVO().getTitle());
            if (item.getItemVO().getItemInfoLines() != null
                    && !item.getItemVO().getItemInfoLines().isEmpty()) {
                goods.setSkuText(String.join(" ", item.getItemVO().getItemInfoLines()));
            }
            if (item.getItemVO().getItemPicUrl() != null && !item.getItemVO().getItemPicUrl().trim().isEmpty()) {
                goods.setImages(Collections.singletonList(item.getItemVO().getItemPicUrl()));
            }
        }
        if (common.getItemId() != null && common.getItemId().matches("\\d+")) {
            goods.setItemId(Long.parseLong(common.getItemId()));
        }
        if (price != null && price.getBuyNum() != null && price.getBuyNum().matches("\\d+")) {
            goods.setQuantity(Integer.parseInt(price.getBuyNum()));
        }
        d.setGoods(goods);
        return d;
    }

    /** Mtop 中文状态 → 入库状态码（12 待发货/21 已发货/22 已完成）。 */
    static Integer toOrderStatus(String statusText) {
        if (statusText == null) {
            return null;
        }
        String compact = statusText.replaceAll("\\s+", "");
        if (compact.contains("取消") || compact.contains("关闭") || compact.contains("退款")) {
            return null;
        }
        if (compact.contains("完成")) {
            return 22;
        }
        if (compact.contains("已发货") || compact.contains("待收货")
                || compact.contains("已收货") || compact.contains("已签收")
                || compact.contains("归还")) {
            return 21;
        }
        if (compact.contains("待发货") || compact.contains("等待卖家发货")
                || compact.contains("已付款")) {
            return STATUS_WAIT_SELLER_SHIP;
        }
        return null;
    }

    /** 元 → 分（BigDecimal 防浮点误差）。 */
    static Long yuanToFen(String yuan) {
        if (yuan == null || yuan.trim().isEmpty()) {
            return null;
        }
        try {
            return new BigDecimal(yuan.trim())
                    .multiply(BigDecimal.valueOf(100))
                    .setScale(0, RoundingMode.HALF_UP)
                    .longValue();
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 毫秒时间戳 → 秒（兼容已是秒的值）。 */
    static Integer toEpochSeconds(String ms) {
        if (ms == null || ms.trim().isEmpty()) {
            return null;
        }
        try {
            long v = Long.parseLong(ms.trim());
            if (v > 10_000_000_000L) {
                v = v / 1000;
            }
            return (int) v;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 脱敏值（含 *）置空，避免把掩码当真实姓名/手机号入库。 */
    private static String cleanMasked(String value) {
        if (value == null || value.contains("*")) {
            return null;
        }
        String v = value.trim();
        return v.isEmpty() ? null : v;
    }

    private static String firstNonBlank(String... candidates) {
        for (String candidate : candidates) {
            if (candidate != null && !candidate.trim().isEmpty()) {
                return candidate;
            }
        }
        return null;
    }

    private Map<String, Object> ingestOneByOrderNo(String orderNo, XianyuIngestRequest req) {
        validateOrderNo(orderNo);
        if (req != null && isExcludedItem(null, req.getItemId())) {
            return excludedItemResult();
        }
        if (hasExpectedOwner(req)) {
            validateAgentSnapshot(req, false);
            PlatformMerchant merchant = resolveAgentRequestMerchant(req);
            RentalOrder existing = findByOrderNo(orderNo);
            if (existing != null) {
                requireExistingIncomeOwner(existing, merchant);
                return already(existing); // Never enrich an already-manually-created order.
            }
            // A current verified realtime snapshot needs no global order-list scan.
            return ingestFromAgentSnapshot(orderNo, req);
        }
        RentalOrder exist = findByOrderNo(orderNo);
        if (exist != null) {
            // 已存在：若 Agent/Cookie 带来更完整字段，则补全 PENDING 单
            if (req != null && Boolean.TRUE.equals(req.getAgentPaidConfirmed())) {
                return enrichExisting(exist, req);
            }
            return already(exist);
        }
        if (req != null && Boolean.TRUE.equals(req.getAgentPaidConfirmed())) {
            return ingestFromAgentSnapshot(orderNo, req);
        }
        XianyuOrderDetail detail = null;
        try {
            detail = findPaidOrder(orderNo);
        } catch (Exception e) {
            log.warn("Goofish 拉单失败，尝试 Agent 快照入库: orderNo={}, caller={}, err={}",
                    orderNo, req != null ? req.getSource() : null, e.getMessage());
        }
        if (detail != null) {
            return ingestDetail(detail, req);
        }
        // 开放平台不可用（如未订购专业版）时：Agent 确认已付款则用快照入库
        if (req != null && Boolean.TRUE.equals(req.getAgentPaidConfirmed())) {
            return ingestFromAgentSnapshot(orderNo, req);
        }
        Map<String, Object> fail = new HashMap<>();
        fail.put("created", false);
        fail.put("message", "未找到已付款闲鱼订单: " + orderNo + "（且无 Agent 已付款快照）");
        return fail;
    }

    private Map<String, Object> ingestFromAgentSnapshot(String orderNo, XianyuIngestRequest req) {
        validateAgentSnapshot(req, true);
        XianyuOrderDetail d = new XianyuOrderDetail();
        d.setOrderNo(orderNo);
        d.setOrderStatus(STATUS_WAIT_SELLER_SHIP);
        d.setReceiverName(firstValidCustomerName(req.getCustomerName(), req.getBuyerNick()));
        d.setReceiverMobile(req.getCustomerMobile());
        if (req.getAddress() != null && !req.getAddress().isEmpty()) {
            d.setAddress(req.getAddress());
        }
        if (req.getTotalRentalFee() != null) {
            d.setPayAmount(req.getTotalRentalFee().multiply(BigDecimal.valueOf(100)).setScale(0, RoundingMode.HALF_UP).longValue());
        } else {
            d.setPayAmount(0L);
        }
        XianyuGoods goods = new XianyuGoods();
        goods.setTitle(req.getEquipmentName() != null ? req.getEquipmentName() : "闲鱼商品");
        if (req.getItemId() != null && req.getItemId().matches("\\d+")) {
            try { goods.setItemId(Long.parseLong(req.getItemId().trim())); } catch (Exception ignored) {}
        }
        d.setGoods(goods);
        // remark 是 ERP 备注拼装结果，不要塞进卖家备注字段
        Map<String, Object> result = ingestDetail(d, req);
        result.put("fromAgentSnapshot", true);
        result.put("source", req.getSource());
        log.info("闲鱼 Agent 快照已处理 caller={}, orderNo={}, created={}",
                req.getSource(), orderNo, result.get("created"));
        return result;
    }

    /** 用 Cookie/Agent 快照补全已有 PENDING 订单的空缺字段 */
    private Map<String, Object> enrichExisting(RentalOrder exist, XianyuIngestRequest req) {
        validateAgentSnapshot(req, false);
        Long expectedEquipmentId = exist.getEquipmentId();
        Integer expectedSendEstimateDays = exist.getSendEstimateDays();
        Integer expectedReturnEstimateDays = exist.getReturnEstimateDays();
        String expectedPickupMethod = exist.getPickupMethod();
        String existingRemark = exist.getRemark() == null ? "" : exist.getRemark().trim();
        boolean agentManagedExistingOrder = exist.getOrderNo() != null
                && exist.getOrderNo().matches("[0-9]{19}")
                && exist.getSourceShopName() != null
                && exist.getSourceShopName().trim().equals(req.getSellerName().trim())
                && !existingRemark.startsWith("闲鱼卖家订单同步");
        Integer normalizedAgentSendEstimateDays = agentManagedExistingOrder
                ? normalizeIngestEstimateDays(
                expectedSendEstimateDays != null ? expectedSendEstimateDays : req.getSendEstimateDays(),
                "发货时效", RentalOrderService.PICKUP_METHOD_EXPRESS, true)
                : null;
        Integer normalizedAgentReturnEstimateDays = agentManagedExistingOrder
                ? normalizeIngestEstimateDays(
                expectedReturnEstimateDays != null ? expectedReturnEstimateDays : req.getReturnEstimateDays(),
                "退货时效", RentalOrderService.PICKUP_METHOD_EXPRESS, true)
                : null;
        boolean requestedDates = req.getStartDate() != null && req.getEndDate() != null;
        boolean placeholderAtRead = hasRentalPeriodPlaceholder(exist);
        LocalDate matchStart = requestedDates && placeholderAtRead ? req.getStartDate() : exist.getStartDate();
        LocalDate matchEnd = requestedDates && placeholderAtRead ? req.getEndDate() : exist.getEndDate();
        Equipment matchedCandidate = null;

        // 所有可能影响排期的路径都保持“设备行 -> 订单行”的统一锁序。
        if (expectedEquipmentId != null && expectedEquipmentId > 0) {
            if (equipmentRepository.findByIdForUpdate(expectedEquipmentId) == null) {
                return manualReview(exist, "订单绑定设备不存在，Agent 快照未写入");
            }
        } else if (req.getEquipmentName() != null && !req.getEquipmentName().trim().isEmpty()
                && matchStart != null && matchEnd != null) {
            matchedCandidate = matchEquipment(req.getEquipmentName().trim(), null, matchStart, matchEnd,
                    agentManagedExistingOrder ? normalizedAgentSendEstimateDays : null,
                    agentManagedExistingOrder ? normalizedAgentReturnEstimateDays : null);
        }

        RentalOrder current = rentalOrderRepository.findByIdForUpdate(exist.getId());
        if (current == null) return manualReview(exist, "订单已不存在，Agent 快照未写入");
        if (!"PENDING".equals(current.getStatus())) {
            return manualReview(current, "仅 PENDING 订单允许 Agent 快照补全");
        }
        if (!Objects.equals(expectedEquipmentId, current.getEquipmentId())) {
            return manualReview(current, "订单设备已被其他操作修改，请重新核对后处理");
        }
        if (agentManagedExistingOrder
                && (!Objects.equals(expectedSendEstimateDays, current.getSendEstimateDays())
                || !Objects.equals(expectedReturnEstimateDays, current.getReturnEstimateDays())
                || !Objects.equals(expectedPickupMethod, current.getPickupMethod()))) {
            return manualReview(current, "订单履约方式或物流时效已被其他操作修改，请重新核对后处理");
        }
        exist = current;
        boolean changed = false;
        boolean rentalDatesSkipped = false;
        String validCustomerName = firstValidCustomerName(req.getCustomerName(), req.getBuyerNick());
        if (validCustomerName != null
                && (isInvalidCustomerName(exist.getCustomerName()) || "闲鱼买家".equals(exist.getCustomerName()))) {
            exist.setCustomerName(validCustomerName);
            changed = true;
        }
        if (exist.getUserNickname() == null && req.getBuyerNick() != null && !req.getBuyerNick().trim().isEmpty()) {
            exist.setUserNickname(req.getBuyerNick().trim());
            changed = true;
        }
        if (req.getCustomerMobile() != null && !req.getCustomerMobile().isEmpty()
                && (exist.getCustomerMobile() == null || "00000000000".equals(exist.getCustomerMobile()))) {
            exist.setCustomerMobile(req.getCustomerMobile());
            changed = true;
        }
        if (req.getTotalRentalFee() != null
                && (exist.getTotalRentalFee() == null || exist.getTotalRentalFee().compareTo(BigDecimal.ZERO) == 0)) {
            exist.setTotalRentalFee(req.getTotalRentalFee());
            changed = true;
        }
        if (req.getDepositAmount() != null && exist.getDepositAmount() == null) {
            exist.setDepositAmount(req.getDepositAmount());
            changed = true;
        }
        if (requestedDates) {
            if (hasRentalPeriodPlaceholder(exist)) {
                if (exist.getEquipmentId() != null && exist.getEquipmentId() > 0) {
                    for (RentalOrder scheduled : rentalOrderRepository.findSchedulingOrdersForUpdate(exist.getEquipmentId())) {
                        if (!scheduled.getId().equals(exist.getId()) && OrderDateConflict.overlapsInclusive(
                                req.getStartDate(), req.getEndDate(),
                                scheduled.getStartDate(), scheduled.getEndDate())) {
                            return manualReview(exist, "Agent 租期与订单 " + scheduled.getOrderNo()
                                    + " 档期冲突，已保留原排期");
                        }
                    }
                }
                exist.setStartDate(req.getStartDate());
                exist.setEndDate(req.getEndDate());
                exist.setRentalDays(req.getRentalDays() != null ? req.getRentalDays()
                        : (int) (req.getEndDate().toEpochDay() - req.getStartDate().toEpochDay()) + 1);
                exist.setRemark(removeRentalPeriodPlaceholder(exist.getRemark()));
                changed = true;
            } else if (!req.getStartDate().equals(exist.getStartDate())
                    || !req.getEndDate().equals(exist.getEndDate())) {
                // 合法一日订单也是权威排期；没有持久化占位标记时绝不自动改期。
                rentalDatesSkipped = true;
            }
        }
        if (agentManagedExistingOrder) {
            if (!RentalOrderService.PICKUP_METHOD_EXPRESS.equals(exist.getPickupMethod())) {
                exist.setPickupMethod(RentalOrderService.PICKUP_METHOD_EXPRESS);
                changed = true;
            }
            if (!Objects.equals(exist.getSendEstimateDays(), normalizedAgentSendEstimateDays)) {
                exist.setSendEstimateDays(normalizedAgentSendEstimateDays);
                changed = true;
            }
            if (!Objects.equals(exist.getReturnEstimateDays(), normalizedAgentReturnEstimateDays)) {
                exist.setReturnEstimateDays(normalizedAgentReturnEstimateDays);
                changed = true;
            }
        }
        if ((exist.getEquipmentId() == null || exist.getEquipmentId() == 0L) && matchedCandidate != null) {
            exist.setEquipmentId(matchedCandidate.getId());
            exist.setEquipmentSn(matchedCandidate.getSn());
            exist.setEquipmentName(matchedCandidate.getName());
            changed = true;
        }
        if (req.getRemark() != null && !req.getRemark().isEmpty()) {
            String old = exist.getRemark() != null ? exist.getRemark() : "";
            String incoming = req.getRemark().trim();
            if (!incoming.isEmpty() && !old.contains(incoming)) {
                exist.setRemark(old.isEmpty() ? incoming : old + " | " + incoming);
                changed = true;
            }
        }
        // 地址始终回写进备注（有则追加，避免被简短 remark 盖掉）
        if (req.getAddress() != null && !req.getAddress().trim().isEmpty()) {
            String merged = appendAddressToRemark(exist.getRemark(), req.getAddress().trim());
            if (!merged.equals(exist.getRemark() != null ? exist.getRemark() : "")) {
                exist.setRemark(merged);
                changed = true;
            }
        }
        if (changed) {
            rentalOrderRepository.updateById(exist);
        }
        Map<String, Object> m = already(exist);
        m.put("enriched", changed);
        m.put("source", req.getSource());
        if (rentalDatesSkipped) {
            m.put("requiresManualReview", true);
            m.put("message", "订单已有权威租期，Agent 日期未自动覆盖");
        }
        return m;
    }

    private XianyuOrderDetail findPaidOrder(String orderNo) {
        return findOrderByStatus(orderNo, STATUS_WAIT_SELLER_SHIP);
    }

    private XianyuOrderDetail findOrderByStatus(String orderNo, int orderStatus) {
        final int pageSize = 50;
        final int maxPages = 100;
        XianyuOrderListRequest listReq = new XianyuOrderListRequest();
        listReq.setOrderStatus(orderStatus);
        listReq.setPageSize(50);
        for (int pageNo = 1; pageNo <= maxPages; pageNo++) {
            listReq.setPageNo(pageNo);
            XianyuOrderListResponse resp = xianyuApiService.queryOrderList(listReq);
            XianyuOrderListResponse.Data data = resp.getData();
            List<XianyuOrderDetail> list = data != null ? data.getList() : null;
            if (list == null || list.isEmpty()) return null;
            for (XianyuOrderDetail d : list) {
                if (orderNo.equals(d.getOrderNo())) return d;
            }
            int total = data.getCount() != null ? data.getCount() : 0;
            if (list.size() < pageSize || (total > 0 && pageNo * pageSize >= total)) return null;
        }
        return null;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Map<String, Object> ingestDetail(XianyuOrderDetail d, XianyuIngestRequest req) {
        if (d == null || d.getOrderNo() == null) {
            Map<String, Object> fail = new HashMap<>();
            fail.put("created", false);
            fail.put("message", "订单数据为空");
            return fail;
        }
        if (!isPaidStatus(d.getOrderStatus())) {
            Map<String, Object> fail = new HashMap<>();
            fail.put("created", false);
            fail.put("message", "仅已付款订单可入库，当前状态=" + d.getOrderStatus());
            return fail;
        }
        validateOrderNo(d.getOrderNo());
        boolean fromAgentSnapshot = req != null && Boolean.TRUE.equals(req.getAgentPaidConfirmed());
        if (fromAgentSnapshot) {
            // 详情可能来自 Cookie，也可能完全由 Agent 快照构造；两种路径都必须
            // 使用 Agent 当前店铺所绑定的运营商户，不能再回退默认闲鱼商户。
            validateAgentSnapshot(req, true);
        }
        PlatformMerchant assertedMerchant = hasExpectedOwner(req) ? resolveAgentRequestMerchant(req) : null;
        RentalOrder exist = findByOrderNo(d.getOrderNo());
        if (exist != null) {
            if (assertedMerchant != null) requireExistingIncomeOwner(exist, assertedMerchant);
            return already(exist);
        }
        if (isExcludedItem(detailItemId(d), req != null ? req.getItemId() : null)) {
            return excludedItemResult();
        }

        // 每个闲鱼店铺按其运营商户的归属用户选择对应的官方免押商户，绝不回退全局默认商户。
        PlatformMerchant sellerMerchant = fromAgentSnapshot
                ? (assertedMerchant != null ? assertedMerchant : resolveAgentRequestMerchant(req))
                : resolveAgentSnapshotMerchant(firstNonBlank(d.getSellerName(), req != null ? req.getSellerName() : null));

        RentalOrder order = new RentalOrder();
        // 与历史闲鱼单一致：ERP 订单号直接用闲鱼单号，便于运营对照
        order.setOrderNo(d.getOrderNo());
        String customerName = firstValidCustomerName(d.getReceiverName(), d.getBuyerNick());
        if (customerName == null) {
            customerName = "闲鱼买家";
        }
        order.setCustomerName(customerName);
        order.setUserNickname(firstNonBlank(d.getBuyerNick(), req != null ? req.getBuyerNick() : null));
        String mobile = d.getReceiverMobile();
        if (mobile == null || mobile.trim().isEmpty()) {
            mobile = "00000000000";
        }
        order.setCustomerMobile(mobile);
        order.setStatus("PENDING");
        order.setDepositStatus("PENDING");
        order.setDepositType("CASH");
        order.setPickupMethod(RentalOrderService.PICKUP_METHOD_EXPRESS);

        long payFen = d.getPayAmount() != null ? d.getPayAmount()
                : (d.getTotalAmount() != null ? d.getTotalAmount() : 0L);
        BigDecimal fee = BigDecimal.valueOf(payFen).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        if (payFen == 0L && req != null && req.getTotalRentalFee() != null) {
            fee = req.getTotalRentalFee();
        }

        String itemTitle = d.getGoods() != null ? d.getGoods().getTitle() : (req != null ? req.getEquipmentName() : "");
        if (cardSellerSync != null && sellerMerchant != null && cardSellerSync.handlesMerchantTitle(sellerMerchant.getId(), itemTitle, firstNonBlank(detailItemId(d),req == null ? null : req.getItemId()))) {
            Map<String,Object> result = new HashMap<>();
            result.put("created", false);
            result.put("skipped", true);
            result.put("reason", "seller_card_sync_owns_sale");
            return result;
        }

        applySellerXianyuOfficialDepositPlatform(order, sellerMerchant);
        order.setXianyuBuyerNick(d.getBuyerNick());
        order.setSourceShopName(fromAgentSnapshot
                ? req.getSellerName().trim()
                : d.getSellerName() != null && !d.getSellerName().trim().isEmpty()
                        ? d.getSellerName().trim() : "闲鱼（Cookie方案）");
        order.setTotalRentalFee(fee);
        if (req != null && req.getDepositAmount() != null) {
            order.setDepositAmount(req.getDepositAmount());
        }

        XianyuGoods goods = d.getGoods();
        String listingTitle = goods != null ? goods.getTitle() : null;
        // 仅会话确认的设备名才绑机；无确认则设备留空，绝不拿营销标题猜绑
        String matchName = null;
        if (req != null && req.getEquipmentName() != null && !req.getEquipmentName().trim().isEmpty()) {
            matchName = req.getEquipmentName().trim();
        }
        String title = listingTitle;
        String skuText = goods != null ? goods.getSkuText() : null;
        order.setEquipmentName(null);
        if (goods != null && goods.getImages() != null && !goods.getImages().isEmpty()) {
            String firstImage = goods.getImages().get(0);
            if (firstImage != null && !firstImage.trim().isEmpty()) {
                order.setCoverImageUrl(firstImage.trim());
            }
        }

        String addr = joinAddr(d);
        if (addr.isEmpty() && req != null && req.getAddress() != null) {
            addr = req.getAddress().trim();
        }
        order.setRemark(buildIngestRemark(d, req, skuText, addr));

        fillRentalDates(order, req, skuText, d.getSellerRemark());
        boolean datesKnown = order.getStartDate() != null && order.getEndDate() != null;
        // DB 约束：start/end 非空；无租期时先占位，运营确认时再改
        if (order.getStartDate() == null) {
            order.setStartDate(LocalDate.now());
        }
        if (order.getEndDate() == null) {
            order.setEndDate(order.getStartDate());
        }
        if (order.getRentalDays() == null) {
            order.setRentalDays((int) (order.getEndDate().toEpochDay() - order.getStartDate().toEpochDay()) + 1);
        }
        if (!datesKnown) {
            order.setRemark(order.getRemark() + " | 租期待同步详情");
        }

        applyEstimateDays(order, req);

        Equipment matched = (datesKnown && matchName != null)
                ? matchEquipment(matchName, skuText, order.getStartDate(), order.getEndDate(),
                order.getSendEstimateDays(), order.getReturnEstimateDays())
                : null;
        if (matched != null) {
            order.setEquipmentId(matched.getId());
            order.setEquipmentSn(matched.getSn());
            order.setEquipmentName(matched.getName());
        } else {
            // 未确认设备：占位 0，名称/时效不填
            order.setEquipmentId(0L);
        }

        if (d.getWaybillNo() != null && !d.getWaybillNo().isEmpty()) {
            order.setTrackingNoSend(d.getWaybillNo());
            order.setLogisticsCompanyName(d.getExpressName());
        }

        if (fromAgentSnapshot) {
            applyOperationMerchant(order, assertedMerchant != null ? assertedMerchant : resolveAgentRequestMerchant(req));
        } else {
            Platform xianyu = resolveXianyuShopPlatform();
            if (xianyu != null) {
                applyOperationMerchant(order, platformService.resolveMerchant(xianyu.getId(), null));
            }
        }

        keepPendingOrderUnassigned(order);

        try {
            rentalOrderRepository.insert(order);
        } catch (DuplicateKeyException e) {
            RentalOrder raced = findByOrderNo(order.getOrderNo());
            if (raced != null) {
                if (assertedMerchant != null) requireExistingIncomeOwner(raced, assertedMerchant);
                log.info("闲鱼订单并发重复入库已幂等处理 orderNo={}", order.getOrderNo());
                return already(raced);
            }
            throw e;
        }
        // MetaObject 可能按当前会话填充 createUser；自动订单必须保持待确认且暂无归属。
        clearPendingAssignment(order);

        boolean needBind = matched == null || order.getEquipmentId() == null || order.getEquipmentId() == 0L;
        // 一日订单是合法租期；只有明确缺失日期并写入占位标记时才提示补全。
        boolean needDates = hasRentalPeriodPlaceholder(order);
        // Agent 已对「已付款」推过 Bark，入库不再重复推
        boolean fromAgent = req != null && Boolean.TRUE.equals(req.getAgentPaidConfirmed());
        if (!fromAgent) {
            if (needBind || needDates) {
                notificationService.notifyXianyuIngestNeedsAttention(order, needBind, needDates);
            } else {
                notificationService.notifyNewOrder(order);
            }
        }

        Map<String, Object> ok = new HashMap<>();
        ok.put("created", true);
        ok.put("orderId", order.getId());
        ok.put("orderNo", order.getOrderNo());
        ok.put("totalRentalFee", order.getTotalRentalFee());
        ok.put("needBindEquipment", needBind);
        ok.put("needRentalDates", needDates);
        return ok;
    }

    /**
     * 把闲鱼卖家订单快照（{@link XianyuSellerOrder}）批量同步为本地租赁订单（状态=待确认）。
     *
     * @param orderIds 指定要同步的闲鱼订单号列表；为空且 syncAll=false 时报错
     * @param syncAll  为 true 时忽略 orderIds，同步所有尚未关联租赁订单的快照
     */
    public Map<String, Object> syncSellerOrdersToRental(List<String> orderIds, boolean syncAll) {
        List<XianyuSellerOrder> targets;
        if (syncAll) {
            targets = sellerOrderRepository.selectList(
                    new LambdaQueryWrapper<XianyuSellerOrder>().isNull(XianyuSellerOrder::getRentalOrderId));
        } else {
            if (orderIds == null || orderIds.isEmpty()) {
                throw new IllegalArgumentException("请选择需要同步的订单，或选择“全部同步”");
            }
            targets = sellerOrderRepository.selectList(
                    new LambdaQueryWrapper<XianyuSellerOrder>().in(XianyuSellerOrder::getOrderId, orderIds));
        }

        int created = 0;
        int skipped = 0;
        int failed = 0;
        List<Map<String, Object>> failures = new ArrayList<>();
        for (XianyuSellerOrder seller : targets) {
            try {
                Map<String, Object> r = selfProvider.getObject().syncOneSellerOrderToRental(seller.getId());
                if (Boolean.TRUE.equals(r.get("created"))) {
                    created++;
                } else {
                    skipped++;
                }
            } catch (Exception e) {
                failed++;
                Map<String, Object> f = new HashMap<>();
                f.put("orderId", seller.getOrderId());
                f.put("message", e.getMessage());
                failures.add(f);
                log.warn("闲鱼卖家订单同步至租赁订单失败 orderId={}: {}", seller.getOrderId(), e.getMessage());
            }
        }
        Map<String, Object> out = new HashMap<>();
        out.put("created", created);
        out.put("skipped", skipped);
        out.put("failed", failed);
        out.put("failures", failures);
        return out;
    }

    /** 定时任务只转换本轮允许同步的账号，避免旧快照绕过账号级 syncEnabled。 */
    public Map<String, Object> syncSellerOrdersToRentalForAccounts(List<Long> accountIds) {
        if (accountIds == null || accountIds.isEmpty()) {
            Map<String, Object> empty = new HashMap<>();
            empty.put("created", 0); empty.put("skipped", 0); empty.put("failed", 0);
            empty.put("failures", Collections.emptyList());
            return empty;
        }
        List<XianyuSellerOrder> targets = sellerOrderRepository.selectList(
                new LambdaQueryWrapper<XianyuSellerOrder>()
                        .in(XianyuSellerOrder::getAccountId, accountIds)
                        .isNull(XianyuSellerOrder::getRentalOrderId));
        return syncSellerOrderTargets(targets);
    }

    private Map<String, Object> syncSellerOrderTargets(List<XianyuSellerOrder> targets) {
        int created = 0, skipped = 0, failed = 0;
        List<Map<String, Object>> failures = new ArrayList<>();
        for (XianyuSellerOrder seller : targets) {
            try {
                Map<String, Object> r = selfProvider.getObject().syncOneSellerOrderToRental(seller.getId());
                if (Boolean.TRUE.equals(r.get("created"))) created++; else skipped++;
            } catch (Exception e) {
                failed++;
                Map<String, Object> f = new HashMap<>();
                f.put("orderId", seller.getOrderId()); f.put("message", e.getMessage()); failures.add(f);
            }
        }
        Map<String, Object> out = new HashMap<>();
        out.put("created", created); out.put("skipped", skipped); out.put("failed", failed); out.put("failures", failures);
        return out;
    }

    /** 单笔快照转租赁订单，独立事务，确保批量同步时单笔失败不影响其它订单。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Map<String, Object> syncOneSellerOrderToRental(final Long sellerOrderId) {
        XianyuSellerOrder snapshot = sellerOrderRepository.selectById(sellerOrderId);
        if (snapshot == null || snapshot.getAccountId() == null) {
            return syncOneSellerOrderToRentalLocked(sellerOrderId);
        }
        return SourceAccountLockManager.shared().withSellerLock(snapshot.getAccountId(), new java.util.function.Supplier<Map<String, Object>>() {
            @Override public Map<String, Object> get() { return syncOneSellerOrderToRentalLocked(sellerOrderId); }
        });
    }

    private Map<String, Object> syncOneSellerOrderToRentalLocked(Long sellerOrderId) {
        Map<String, Object> result = new HashMap<>();
        XianyuSellerOrder seller = sellerOrderRepository.selectById(sellerOrderId);
        if (seller == null || seller.getOrderId() == null || seller.getOrderId().trim().isEmpty()) {
            result.put("created", false);
            result.put("message", "订单快照不存在");
            return result;
        }
        
        if (isExcludedItem(seller.getItemId(), null)) {
            return excludedItemResult();
        }
        if (seller.getRentalOrderId() != null) {
            // 老订单可能是封面图字段上线前同步的，趁这次顺手补一下，不用等重新生成订单
            RentalOrder linked = rentalOrderRepository.selectById(seller.getRentalOrderId());
            backfillCoverImage(linked, seller);
            backfillAuthoritativeRentalPeriod(linked, seller);
            result.put("created", false);
            result.put("message", "已关联租赁订单");
            result.put("orderId", seller.getRentalOrderId());
            return result;
        }
        // Resolve the account-owned merchant before an idempotent link too; matching an external
        // order number alone would otherwise attach this source to another merchant's settlement snapshot.
        PlatformMerchant sourceMerchant = resolveSellerAccountMerchant(seller.getAccountId());
        RentalOrder exist = findByOrderNo(seller.getOrderId());
        if (exist != null) {
            requireExistingOrderMatchesSourceMerchant(exist, sourceMerchant);
            // 租赁订单已存在且权威运营归属一致，才补齐来源快照关联。
            seller.setRentalOrderId(exist.getId());
            sellerOrderRepository.updateById(seller);
            backfillCoverImage(exist, seller);
            backfillAuthoritativeRentalPeriod(exist, seller);
            result.put("created", false);
            result.put("message", "租赁订单已存在，已补齐关联");
            result.put("orderId", exist.getId());
            return result;
        }

        if (seller.getRentalAmount() == null) {
            result.put("created", false);
            result.put("message", "卖家订单金额待核对，不能把实付总额自动作为租金；请在来源订单转入时填写租金");
            return result;
        }
        RentalOrder order = new RentalOrder();
        // 与既有闲鱼入库口径一致：ERP 订单号直接用闲鱼单号，便于运营对照
        order.setOrderNo(seller.getOrderId());
        // 优先用闲鱼收货信息里的收件人姓名/手机号（可能脱敏），没有再退回闲鱼昵称/占位手机号
        boolean hasReceiverName = seller.getReceiverName() != null && !seller.getReceiverName().trim().isEmpty();
        boolean hasReceiverMobile = seller.getReceiverMobile() != null && !seller.getReceiverMobile().trim().isEmpty();
        String customerName = hasReceiverName ? seller.getReceiverName().trim()
                : seller.getBuyerNick() != null && !seller.getBuyerNick().trim().isEmpty()
                        ? seller.getBuyerNick().trim() : "闲鱼买家";
        order.setCustomerName(customerName);
        order.setUserNickname(seller.getBuyerNick());
        order.setCustomerMobile(hasReceiverMobile ? seller.getReceiverMobile().trim() : "00000000000");
        order.setStatus("PENDING");
        order.setDepositStatus("PENDING");
        order.setDepositType("CASH");
        order.setPickupMethod(RentalOrderService.PICKUP_METHOD_EXPRESS);
        // 卖家单自动转入没有请求时效；在写库前按邮寄规则确定 2/2。
        applyEstimateDays(order, null);
        applySellerXianyuOfficialDepositPlatform(order, sourceMerchant);
        order.setTotalRentalFee(seller.getRentalAmount());
        order.setCoverImageUrl(seller.getCoverImageUrl());
        // 未确认设备：占位 0，名称留空，运营人工绑机
        order.setEquipmentId(0L);

        LocalDate start = seller.getRentalStartDate();
        LocalDate end = seller.getRentalEndDate();
        boolean datesKnown = start != null && end != null;
        if (!datesKnown) {
            // DB 约束：起止日期非空；未知租期先占位当天，运营确认后再改
            start = LocalDate.now();
            end = start;
        }
        order.setStartDate(start);
        order.setEndDate(end);
        order.setRentalDays(seller.getRentalDays() != null ? seller.getRentalDays()
                : (int) (end.toEpochDay() - start.toEpochDay()) + 1);

        StringBuilder remark = new StringBuilder("闲鱼卖家订单同步");
        if (seller.getTitle() != null && !seller.getTitle().trim().isEmpty()) {
            remark.append("：").append(seller.getTitle().trim());
        }
        if (seller.getRentalPeriodText() != null && !seller.getRentalPeriodText().trim().isEmpty()) {
            remark.append(" | ").append(seller.getRentalPeriodText().trim());
        }
        if (seller.getReceiverAddress() != null && !seller.getReceiverAddress().trim().isEmpty()) {
            remark.append(" | 收货地址：").append(seller.getReceiverAddress().trim());
        }
        if (Boolean.TRUE.equals(seller.getReceiverInfoMasked())) {
            remark.append(" | 收件信息为闲鱼脱敏展示，发货前请到闲鱼后台核对真实姓名/手机号/地址");
        }
        if (!datesKnown) {
            remark.append(" | 租期待同步详情");
        }
        order.setRemark(remark.toString());

        applyOperationMerchant(order, sourceMerchant);
        keepPendingOrderUnassigned(order);

        try {
            rentalOrderRepository.insert(order);
        } catch (DuplicateKeyException e) {
            RentalOrder raced = findByOrderNo(order.getOrderNo());
            if (raced != null) {
                requireExistingOrderMatchesSourceMerchant(raced, sourceMerchant);
                seller.setRentalOrderId(raced.getId());
                sellerOrderRepository.updateById(seller);
                result.put("created", false);
                result.put("message", "并发写入，已补齐关联");
                result.put("orderId", raced.getId());
                return result;
            }
            throw e;
        }
        // MetaObject 可能按当前会话填充 createUser；自动订单必须保持待确认且暂无归属。
        clearPendingAssignment(order);

        seller.setRentalOrderId(order.getId());
        sellerOrderRepository.updateById(seller);

        notificationService.notifyXianyuIngestNeedsAttention(order, true, !datesKnown);

        result.put("created", true);
        result.put("orderId", order.getId());
        result.put("orderNo", order.getOrderNo());
        result.put("needBindEquipment", true);
        result.put("needRentalDates", !datesKnown);
        return result;
    }

    
    private static final String[] STORAGE_CARD_KEYWORDS = {
        "内存卡", "存储卡", "TF卡", "TF 内存卡", "SD卡"
    };

    public static boolean isStorageCardOrder(String title) {
        if (title == null || title.trim().isEmpty()) return false;
        String upper = title.toUpperCase(Locale.ROOT);
        for (String kw : STORAGE_CARD_KEYWORDS) {
            if (upper.contains(kw.toUpperCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private boolean isExcludedItem(String detailItemId, String agentItemId) {
        if (rentalOrderExclusionStore == null) return false;
        String detail = detailItemId == null ? "" : detailItemId.trim();
        String agent = agentItemId == null ? "" : agentItemId.trim();
        return (!detail.isEmpty() && rentalOrderExclusionStore.isExcluded(detail))
                || (!agent.isEmpty() && rentalOrderExclusionStore.isExcluded(agent));
    }

    private static String detailItemId(XianyuOrderDetail detail) {
        XianyuGoods goods = detail != null ? detail.getGoods() : null;
        Long itemId = goods != null ? goods.getItemId() : null;
        return itemId == null ? null : String.valueOf(itemId);
    }

    private static Map<String, Object> excludedItemResult() {
        Map<String, Object> result = new HashMap<String, Object>();
        result.put("created", false);
        result.put("skipped", true);
        result.put("reason", "excluded_item_id");
        result.put("message", "商品 ID 已配置为不自动转租赁订单");
        return result;
    }

    /**
     * 闲鱼自动订单仍以 CASH 表示闲鱼侧押金方式，但 ERP 侧绑定卖家归属用户在“闲鱼官方免押”下的商户。
     * 不使用跨店铺全局默认商户；缺少平台、归属或唯一商户时拒绝建单，避免押金结算归属串店。
     */
    private void applySellerXianyuOfficialDepositPlatform(RentalOrder order, PlatformMerchant sellerMerchant) {
        if (depositPlatformService == null) {
            log.error("闲鱼订单默认免押平台服务未初始化，终止自动入库 orderNo={}", order.getOrderNo());
            throw new IllegalStateException("deposit_platform_unavailable");
        }
        DepositPlatform official = depositPlatformService.findByCode(DepositPlatform.CODE_XIANYU_OFFICIAL);
        if (official == null) {
            log.error("闲鱼订单缺少代码为 {} 的闲鱼官方免押平台，终止自动入库 orderNo={}",
                    DepositPlatform.CODE_XIANYU_OFFICIAL, order.getOrderNo());
            throw new IllegalStateException("deposit_platform_unavailable");
        }
        if (sellerMerchant == null || sellerMerchant.getOwnerUserId() == null) {
            throw new IllegalStateException("shop_mapping_missing");
        }
        List<DepositPlatformMerchant> candidates = depositPlatformService.listMerchantsByPlatformId(official.getId());
        DepositPlatformMerchant merchant = selectSellerDepositMerchant(candidates, sellerMerchant.getOwnerUserId());
        if (!Objects.equals(official.getId(), merchant.getDepositPlatformId())) {
            throw new IllegalStateException("deposit_merchant_platform_mismatch");
        }
        order.setDepositPlatformId(official.getId());
        applyDepositMerchant(order, merchant);
    }

    /** 按店铺运营归属用户隔离；同一归属有多家官方商户时必须有唯一标记的默认商户。 */
    private DepositPlatformMerchant selectSellerDepositMerchant(List<DepositPlatformMerchant> candidates,
                                                                 Long ownerUserId) {
        if (ownerUserId == null) throw new IllegalStateException("shop_mapping_missing");
        List<DepositPlatformMerchant> matches = new ArrayList<>();
        if (candidates != null) {
            for (DepositPlatformMerchant candidate : candidates) {
                if (candidate != null && Objects.equals(ownerUserId, candidate.getOwnerUserId())) matches.add(candidate);
            }
        }
        if (matches.isEmpty()) throw new IllegalStateException("deposit_merchant_mapping_missing");
        if (matches.size() == 1) return matches.get(0);
        List<DepositPlatformMerchant> defaults = new ArrayList<>();
        for (DepositPlatformMerchant match : matches) {
            if (Boolean.TRUE.equals(match.getIsDefault())) defaults.add(match);
        }
        if (defaults.size() == 1) return defaults.get(0);
        throw new IllegalStateException("deposit_merchant_mapping_ambiguous");
    }

    /** 已关联的老订单若还没有封面图（该字段是后加的），趁着这次同步顺手补上，不需要重新生成订单 */
    private void backfillCoverImage(RentalOrder order, XianyuSellerOrder seller) {
        if (order == null) return;
        String existing = order.getCoverImageUrl();
        String candidate = seller.getCoverImageUrl();
        if ((existing == null || existing.trim().isEmpty()) && candidate != null && !candidate.trim().isEmpty()) {
            int updated = rentalOrderRepository.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<RentalOrder>()
                    .eq(RentalOrder::getId, order.getId())
                    .and(w -> w.isNull(RentalOrder::getCoverImageUrl).or().eq(RentalOrder::getCoverImageUrl, ""))
                    .set(RentalOrder::getCoverImageUrl, candidate));
            if (updated == 1) order.setCoverImageUrl(candidate);
        }
    }

    /** 仅自动修复仍处于待确认、明确带占位标记的订单；人工排期和已流转订单保持不动。 */
    private void backfillAuthoritativeRentalPeriod(RentalOrder order, XianyuSellerOrder seller) {
        if (order == null || seller.getRentalStartDate() == null || seller.getRentalEndDate() == null) return;
        // 与普通排期写入保持相同锁序：设备行 -> 订单行，避免与自动绑机形成反向锁死。
        Long expectedEquipmentId = order.getEquipmentId();
        if (expectedEquipmentId != null && expectedEquipmentId > 0
                && equipmentRepository.findByIdForUpdate(expectedEquipmentId) == null) return;
        RentalOrder current = rentalOrderRepository.findByIdForUpdate(order.getId());
        if (current == null || !"PENDING".equals(current.getStatus()) || current.getRemark() == null
                || !current.getRemark().contains("租期待同步详情")) return;
        if (!java.util.Objects.equals(expectedEquipmentId, current.getEquipmentId())) return;
        order = current;
        LocalDate start = seller.getRentalStartDate();
        LocalDate end = seller.getRentalEndDate();
        if (end.isBefore(start)) return;
        int days = seller.getRentalDays() != null ? seller.getRentalDays()
                : (int) (end.toEpochDay() - start.toEpochDay()) + 1;
        if (start.equals(order.getStartDate()) && end.equals(order.getEndDate())
                && Integer.valueOf(days).equals(order.getRentalDays())) return;
        if (order.getEquipmentId() != null && order.getEquipmentId() > 0) {
            for (RentalOrder existing : rentalOrderRepository.findSchedulingOrdersForUpdate(order.getEquipmentId())) {
                if (!existing.getId().equals(order.getId()) && OrderDateConflict.overlapsInclusive(
                        start, end, existing.getStartDate(), existing.getEndDate())) {
                    log.warn("闲鱼租期回填跳过：订单 {} 与 {} 档期冲突", order.getOrderNo(), existing.getOrderNo());
                    return;
                }
            }
        }
        order.setStartDate(start);
        order.setEndDate(end);
        order.setRentalDays(days);
        if (order.getRemark() != null) {
            order.setRemark(order.getRemark().replace(" | 租期待同步详情", ""));
        }
        rentalOrderRepository.updateById(order);
    }

    private void fillRentalDates(RentalOrder order, XianyuIngestRequest req, String skuText, String sellerRemark) {
        if (req != null) {
            if (req.getStartDate() != null) order.setStartDate(req.getStartDate());
            if (req.getEndDate() != null) order.setEndDate(req.getEndDate());
            if (req.getRentalDays() != null) order.setRentalDays(req.getRentalDays());
        }
        if (order.getStartDate() != null && order.getEndDate() != null) {
            if (order.getRentalDays() == null) {
                order.setRentalDays((int) (order.getEndDate().toEpochDay() - order.getStartDate().toEpochDay()) + 1);
            }
            return;
        }
        String text = ((skuText != null ? skuText : "") + " " + (sellerRemark != null ? sellerRemark : "")).trim();
        Matcher m = DATE_RANGE.matcher(text);
        if (m.find()) {
            int year = LocalDate.now().getYear();
            LocalDate start = LocalDate.of(year, Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
            LocalDate end = LocalDate.of(year, Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4)));
            if (end.isBefore(start)) end = end.plusYears(1);
            order.setStartDate(start);
            order.setEndDate(end);
            order.setRentalDays((int) (end.toEpochDay() - start.toEpochDay()) + 1);
            return;
        }
        Matcher dm = DAYS_RE.matcher(text);
        if (dm.find() && order.getRentalDays() == null) {
            order.setRentalDays(Integer.parseInt(dm.group(1)));
        }
    }

    private void applyEstimateDays(RentalOrder order, XianyuIngestRequest req) {
        if (req != null) {
            if (req.getSendEstimateDays() != null && req.getSendEstimateDays() >= 0) {
                order.setSendEstimateDays(req.getSendEstimateDays());
            }
            if (req.getReturnEstimateDays() != null && req.getReturnEstimateDays() >= 0) {
                order.setReturnEstimateDays(req.getReturnEstimateDays());
            }
        }
        String pickupMethod = RentalOrderService.normalizePickupMethod(order.getPickupMethod());
        order.setPickupMethod(pickupMethod);
        boolean fromAgentSnapshot = req != null && Boolean.TRUE.equals(req.getAgentPaidConfirmed());
        order.setSendEstimateDays(normalizeIngestEstimateDays(
                order.getSendEstimateDays(), "发货时效", pickupMethod, fromAgentSnapshot));
        order.setReturnEstimateDays(normalizeIngestEstimateDays(
                order.getReturnEstimateDays(), "退货时效", pickupMethod, fromAgentSnapshot));
    }

    private int normalizeIngestEstimateDays(Integer estimateDays, String fieldName,
                                            String pickupMethod, boolean fromAgentSnapshot) {
        String normalizedPickupMethod = RentalOrderService.normalizePickupMethod(pickupMethod);
        int normalized = RentalOrderService.normalizeEstimateDays(
                estimateDays, fieldName, normalizedPickupMethod);
        if (fromAgentSnapshot && RentalOrderService.PICKUP_METHOD_EXPRESS.equals(normalizedPickupMethod)) {
            return Math.max(2, normalized);
        }
        return normalized;
    }

    /** 优先鱼小铺 1.6%，其次默认平台，再回退普通闲鱼 */
    private Platform resolveXianyuShopPlatform() {
        try {
            Platform pro = platformService.findByCode(Platform.CODE_XIANYU_PRO);
            if (pro != null) return pro;
        } catch (Exception ignored) {}
        try {
            Platform def = platformService.findDefault();
            if (def != null) return def;
        } catch (Exception ignored) {}
        try {
            return platformService.findByCode(Platform.CODE_XIANYU);
        } catch (Exception ignored) {
            return null;
        }
    }

    /** Existing orders are immutable settlement snapshots; only link a source when all authoritative fields agree. */
    private void requireExistingOrderMatchesSourceMerchant(RentalOrder existing, PlatformMerchant sourceMerchant) {
        Platform parent = platformService.getById(sourceMerchant.getPlatformId());
        boolean matches = parent != null
                && Objects.equals(existing.getPlatformId(), parent.getId())
                && Objects.equals(existing.getPlatformName(), parent.getName())
                && Objects.equals(existing.getPlatformMerchantId(), sourceMerchant.getId())
                && Objects.equals(existing.getPlatformMerchantName(), sourceMerchant.getName())
                && Objects.equals(existing.getPlatformFeeRate(), sourceMerchant.getFeeRate())
                && Objects.equals(existing.getIncomeUserId(), sourceMerchant.getOwnerUserId())
                && Objects.equals(existing.getSoftwareFeeUserId(), sourceMerchant.getOwnerUserId());
        if (!matches) {
            throw new IllegalStateException("同订单号租赁订单的运营归属与当前来源商户不一致，未建立关联");
        }
    }

    private void applyOperationMerchant(RentalOrder order, PlatformMerchant merchant) {
        if (merchant == null) throw new IllegalStateException("未找到可用的闲鱼运营商户");
        Platform parent = platformService.getById(merchant.getPlatformId());
        if (parent == null) throw new IllegalStateException("闲鱼运营商户所属平台不存在");
        order.setPlatformId(parent.getId());
        order.setPlatformName(parent.getName());
        order.setPlatformMerchantId(merchant.getId());
        order.setPlatformMerchantName(merchant.getName());
        order.setPlatformFeeRate(merchant.getFeeRate());
        order.setIncomeUserId(merchant.getOwnerUserId());
        order.setSoftwareFeeUserId(merchant.getOwnerUserId());
    }

    /** 卖家账号同步的订单必须使用账号明确绑定的运营商户，绝不回退全局默认商户。 */
    private PlatformMerchant resolveSellerAccountMerchant(Long accountId) {
        if (sellerAccountService == null) {
            throw new IllegalStateException("卖家账号服务未初始化，无法解析运营商户");
        }
        if (accountId == null) {
            throw new IllegalStateException("卖家订单未关联来源账号，无法转为租赁订单");
        }
        com.dji.entity.XianyuSellerAccount account = sellerAccountService.requireById(accountId);
        if (account.getPlatformMerchantId() == null) {
            throw new IllegalStateException("卖家账号[" + account.getName() + "]未关联运营商户");
        }
        PlatformMerchant merchant = platformService.getMerchantById(account.getPlatformMerchantId());
        if (merchant == null) {
            throw new IllegalStateException("卖家账号[" + account.getName() + "]关联的运营商户不存在或已停用");
        }
        return merchant;
    }

    /**
     * Agent 回填没有本系统来源账号 ID，只允许以店铺名与启用中的卖家账号做字节级精确匹配。
     * 名称模糊命中、缺失绑定或已停用账号都必须中止建单，等待运营完成明确映射后再由 Agent 重试。
     */
    private static boolean hasExpectedOwner(XianyuIngestRequest req) {
        return req != null && req.getExpectedOwnerUsername() != null
                && !req.getExpectedOwnerUsername().trim().isEmpty();
    }

    private PlatformMerchant resolveAgentRequestMerchant(XianyuIngestRequest req) {
        if (agentShopResolver != null) {
            return agentShopResolver.resolve(req.getSellerName(), req.getExpectedOwnerUsername()).getMerchant();
        }
        if (hasExpectedOwner(req)) throw new IllegalArgumentException("shop_resolver_unavailable");
        return resolveAgentSnapshotMerchant(req.getSellerName());
    }

    private void requireExistingIncomeOwner(RentalOrder existing, PlatformMerchant merchant) {
        if (!Objects.equals(existing.getPlatformMerchantId(), merchant.getId())
                || !Objects.equals(existing.getIncomeUserId(), merchant.getOwnerUserId())) {
            throw new IllegalArgumentException("existing_order_owner_mismatch");
        }
    }

    private PlatformMerchant resolveAgentSnapshotMerchant(String sellerName) {
        String normalized = sellerName == null ? "" : sellerName.trim();
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("Agent 快照缺少店铺名，无法解析运营商户");
        }
        if (sellerAccountRepository == null) {
            throw new IllegalStateException("卖家账号仓库未初始化，无法解析运营商户");
        }
        List<XianyuSellerAccount> candidates = sellerAccountRepository.selectList(
                new LambdaQueryWrapper<XianyuSellerAccount>()
                        .eq(XianyuSellerAccount::getName, normalized)
                        .eq(XianyuSellerAccount::getEnabled, true)
                        .eq(XianyuSellerAccount::getDeleteStatus, false));
        List<XianyuSellerAccount> exact = new ArrayList<>();
        if (candidates != null) {
            for (XianyuSellerAccount candidate : candidates) {
                if (candidate != null && normalized.equals(candidate.getName() == null ? "" : candidate.getName().trim())) {
                    exact.add(candidate);
                }
            }
        }
        if (exact.isEmpty()) {
            throw new IllegalStateException("Agent 店铺未匹配启用的卖家账号，请先绑定运营商户");
        }
        if (exact.size() > 1) {
            throw new IllegalStateException("Agent 店铺匹配到多个卖家账号，请先清理重复绑定");
        }
        XianyuSellerAccount account = exact.get(0);
        if (account.getPlatformMerchantId() == null) {
            throw new IllegalStateException("Agent 店铺未关联运营商户，请先完成绑定");
        }
        PlatformMerchant merchant = platformService.getMerchantById(account.getPlatformMerchantId());
        if (merchant == null) {
            throw new IllegalStateException("Agent 店铺关联的运营商户不存在或已停用");
        }
        return merchant;
    }

    private void applyDepositMerchant(RentalOrder order, DepositPlatformMerchant merchant) {
        if (merchant == null) throw new IllegalStateException("deposit_merchant_mapping_missing");
        DepositPlatform parent = depositPlatformService.getById(merchant.getDepositPlatformId());
        if (parent == null) throw new IllegalStateException("deposit_platform_unavailable");
        order.setDepositPlatformId(parent.getId());
        order.setDepositPlatformName(parent.getName());
        order.setDepositPlatformMerchantId(merchant.getId());
        order.setDepositPlatformMerchantName(merchant.getName());
        order.setDepositFeeRate(merchant.getFeeRate());
        order.setDepositFixedFee(parent.getFixedFee() == null
                ? BigDecimal.ZERO.setScale(3, RoundingMode.HALF_UP) : parent.getFixedFee());
        order.setDepositFeeUserId(merchant.getOwnerUserId());
    }

    /** 自动入库只清空操作人相关归属；平台结算归属在创建时冻结为商户快照。 */
    private void keepPendingOrderUnassigned(RentalOrder order) {
        order.setCreateUser(null);
        order.setExpressUserId(null);
        order.setPromoterCommissionUserId(null);
    }

    private void clearPendingAssignment(RentalOrder order) {
        if (order == null || order.getId() == null) return;
        keepPendingOrderUnassigned(order);
        rentalOrderRepository.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<RentalOrder>()
                .set(RentalOrder::getCreateUser, null)
                .set(RentalOrder::getExpressUserId, null)
                .set(RentalOrder::getPromoterCommissionUserId, null)
                .eq(RentalOrder::getId, order.getId())
                .eq(RentalOrder::getStatus, "PENDING"));
    }

    Equipment matchEquipment(String title, String skuText, LocalDate startDate, LocalDate endDate) {
        return matchEquipment(title, skuText, startDate, endDate, null, null);
    }

    private Equipment matchEquipment(String title, String skuText, LocalDate startDate, LocalDate endDate,
                                     Integer sendEstimateDays, Integer returnEstimateDays) {
        String hay = normalizeEquipText((title != null ? title : "") + " " + (skuText != null ? skuText : ""));
        if (hay.isEmpty() || startDate == null || endDate == null || endDate.isBefore(startDate)) return null;
        // 自动入库绝不能在无法按同一排程规则复核时绕过直发链路；手工单仍可由运营选择。
        if (equipmentRecommendationService == null) {
            log.warn("闲鱼设备自动匹配跳过：设备推荐校验器未初始化");
            return null;
        }

        Category matchedCategory = matchCategoryModel(hay);
        if (matchedCategory == null) {
            log.info("闲鱼设备自动匹配跳过：无法唯一确认机型 title={}, sku={}", title, skuText);
            return null;
        }
        // 同一分类的自动匹配先锁分类行，保证候选设备选择串行，并避免多设备锁顺序死锁。
        matchedCategory = categoryRepository.findByIdForUpdate(matchedCategory.getId());
        if (matchedCategory == null || !Boolean.TRUE.equals(matchedCategory.getStatus())) {
            return null;
        }

        boolean wantPro = hay.contains("pro") || hay.contains("全能") || hay.contains("creator");
        boolean wantStandard = !wantPro && (hay.contains("标准") || hay.contains("pocket4") || hay.contains("pocket"));

        List<Equipment> all = equipmentRepository.selectList(
                new LambdaQueryWrapper<Equipment>()
                        .eq(Equipment::getDeleteStatus, false)
                        // 当前在租不代表未来租期不可用，最终仍由档期检查决定。
                        .in(Equipment::getStatus, Arrays.asList("AVAILABLE", "RENTED"))
                        .eq(Equipment::getCategoryId, matchedCategory.getId())
        );
        List<EquipmentCandidate> candidates = new ArrayList<>();
        for (Equipment e : all) {
            if (e.getName() == null) continue;
            String name = normalizeEquipText(e.getName());
            int score = scoreEquipmentMatch(hay, name, wantPro, wantStandard);
            if (score >= 4) candidates.add(new EquipmentCandidate(e.getId(), score));
        }
        candidates.sort(Comparator
                .comparingInt((EquipmentCandidate c) -> c.score).reversed()
                .thenComparingLong(c -> c.equipmentId));

        for (EquipmentCandidate candidate : candidates) {
            // 所有自动匹配事务都先锁设备行，再用 FOR UPDATE 当前读重查档期。
            Equipment locked = equipmentRepository.findByIdForUpdate(candidate.equipmentId);
            if (locked == null
                    || (!"AVAILABLE".equals(locked.getStatus()) && !"RENTED".equals(locked.getStatus()))
                    || !matchedCategory.getId().equals(locked.getCategoryId())) {
                continue;
            }
            if (equipmentService.isAvailableWithShippingForUpdate(
                    locked.getId(), startDate, endDate)
                    && equipmentRecommendationService.isAutoAssignmentWarehouseFeasible(
                    locked.getId(), startDate, endDate, sendEstimateDays, returnEstimateDays)) {
                return locked;
            }
        }
        return null;
    }

    private static class EquipmentCandidate {
        final Long equipmentId;
        final int score;

        EquipmentCandidate(Long equipmentId, int score) {
            this.equipmentId = equipmentId;
            this.score = score;
        }
    }

    /**
     * 商品文本唯一命中一个分类/型号时才允许自动绑机。
     * 闲鱼标题常只有「DJI Pocket」这类营销文案，需按机型族+版本消歧（默认标准版）。
     */
    private Category matchCategoryModel(String hay) {
        List<Category> categories = categoryRepository.selectList(
                new LambdaQueryWrapper<Category>()
                        .eq(Category::getDeleteStatus, false)
                        .eq(Category::getStatus, true));
        String hayModel = detectEquipModel(hay);
        boolean wantPro = hay.contains("pro") || hay.contains("creator");
        boolean wantCombo = hay.contains("全能") || hay.contains("combo");
        boolean wantStandard = !wantPro && !wantCombo;

        Category best = null;
        int bestScore = 0;
        boolean tied = false;
        for (Category category : categories) {
            String name = normalizeEquipText(category.getName());
            String code = normalizeEquipText(category.getCode());
            int score = scoreCategoryMatch(hay, hayModel, name, code, wantPro, wantCombo, wantStandard);
            if (score <= 0) continue;
            if (score > bestScore) {
                best = category;
                bestScore = score;
                tied = false;
            } else if (score == bestScore && best != null && !best.getId().equals(category.getId())) {
                tied = true;
            }
        }
        return tied ? null : best;
    }

    private static int scoreCategoryMatch(String hay, String hayModel, String name, String code,
                                          boolean wantPro, boolean wantCombo, boolean wantStandard) {
        int score = 0;
        if (name.length() >= 3 && hay.contains(name)) score += 100 + name.length();
        if (code.length() >= 3 && hay.contains(code)) score += 100 + code.length();

        String catModel = detectEquipModel(name + " " + code);
        if (hayModel != null && hayModel.equals(catModel)) {
            score += 50;
            boolean catPro = name.contains("pro") || code.contains("pro");
            boolean catCombo = name.contains("全能") || name.contains("combo") || code.contains("combo");
            boolean catStandard = (name.contains("标准") || code.contains("standard")) && !catPro;
            if (wantPro && catPro) score += 30;
            else if (wantCombo && catCombo) score += 30;
            else if (wantStandard && catStandard) score += 30;
            else if (wantStandard && catPro) score -= 40;
            else if (wantStandard && catCombo) score -= 25;
            else if (wantPro && !catPro) score -= 30;
            else if (wantCombo && !catCombo) score -= 30;
        }
        return score;
    }

    /** 识别机型族：pocket4 / pocket3 / lunaultra 等 */
    private static String detectEquipModel(String text) {
        if (text == null || text.isEmpty()) return null;
        if (text.contains("pocket4") || text.contains("pk4")) return "pocket4";
        if (text.contains("pocket3") || text.contains("pk3")) return "pocket3";
        if (text.contains("pocket2") || text.contains("pk2")) return "pocket2";
        if (text.contains("lunaultra") || text.contains("luna")) return "lunaultra";
        return null;
    }

    private static int scoreEquipmentMatch(String hay, String name, boolean wantPro, boolean wantStandard) {
        int score = 0;
        if (hay.contains(name) || name.contains(hay)) {
            score = Math.max(name.length(), 8);
        }
        for (String part : name.split("[\\s/#|_\\-]+")) {
            if (part.length() >= 2 && hay.contains(part)) {
                score += part.length();
            }
        }
        // 型号族：标题只有 Pocket 时优先 Pocket4 标准版
        if (hay.contains("pocket4") && name.contains("pocket4")) score += 12;
        else if (hay.contains("pocket") && name.contains("pocket4")) score += 8;
        if (wantStandard && name.contains("标准") && !name.contains("pro") && !name.contains("全能")) score += 10;
        if (wantPro && (name.contains("pro") || name.contains("全能"))) score += 10;
        if (!wantPro && (name.contains("pro") || name.contains("全能"))) score -= 6;
        return score;
    }

    /** 统一设备匹配文本：去品牌空格，Pocket → pocket4 */
    private static String normalizeEquipText(String raw) {
        if (raw == null) return "";
        String t = raw.toLowerCase(Locale.ROOT)
                .replace("大疆", "")
                .replace("dji", "")
                .replaceAll("[（(].*?[）)]", "")
                .replaceAll("\\s+", "");
        t = t.replace("pocket4", "pocket4");
        if (t.contains("pocket") && !t.contains("pocket4") && !t.contains("pocket3") && !t.contains("pocket2")) {
            t = t.replace("pocket", "pocket4");
        }
        return t;
    }

    static boolean isInvalidCustomerName(String value) {
        return value == null
                || value.trim().isEmpty()
                || TRADE_STATUS_NAME_RE.matcher(value.trim()).find();
    }

    private static String firstValidCustomerName(String... candidates) {
        for (String candidate : candidates) {
            if (!isInvalidCustomerName(candidate)) {
                return candidate.trim();
            }
        }
        return null;
    }

    private RentalOrder findByOrderNo(String orderNo) {
        return rentalOrderRepository.findByOrderNo(orderNo);
    }

    static void validateOrderNo(String orderNo) {
        if (orderNo == null || orderNo.trim().isEmpty() || orderNo.length() > 50
                || !orderNo.matches("[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException("snapshot_order_no_invalid");
        }
    }

    private static void validateAgentSnapshot(XianyuIngestRequest req, boolean creating) {
        if (req == null || !Boolean.TRUE.equals(req.getAgentPaidConfirmed())
                || req.getSource() == null || req.getSource().trim().isEmpty()) {
            throw new IllegalArgumentException("snapshot_source_missing");
        }
        assertRealtimeAgentSource(req);
        String sellerName = req.getSellerName();
        if (sellerName == null || sellerName.trim().isEmpty() || sellerName.trim().length() > 100) {
            throw new IllegalArgumentException("snapshot_seller_name_invalid");
        }
        if ((req.getStartDate() == null) != (req.getEndDate() == null)) {
            throw new IllegalArgumentException("snapshot_rental_period_incomplete");
        }
        if (req.getStartDate() != null) {
            if (req.getEndDate().isBefore(req.getStartDate())) {
                throw new IllegalArgumentException("snapshot_rental_period_invalid");
            }
            int days = (int) (req.getEndDate().toEpochDay() - req.getStartDate().toEpochDay()) + 1;
            if (req.getRentalDays() != null && req.getRentalDays() != days) {
                throw new IllegalArgumentException("snapshot_rental_days_mismatch");
            }
        } else if (req.getRentalDays() != null && req.getRentalDays() <= 0) {
            throw new IllegalArgumentException("snapshot_rental_days_invalid");
        }
        if (req.getTotalRentalFee() != null && req.getTotalRentalFee().compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("snapshot_total_fee_invalid");
        }
        if (req.getDepositAmount() != null && req.getDepositAmount().compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("snapshot_deposit_invalid");
        }
        if (creating) {
            String customer = req.getCustomerName() != null ? req.getCustomerName() : req.getBuyerNick();
            if (customer == null || customer.trim().isEmpty()
                    || req.getTotalRentalFee() == null
                    || req.getTotalRentalFee().compareTo(BigDecimal.ZERO) <= 0) {
                // 设备可空：会话未确认机型时允许先入库，运营再绑机
                throw new IllegalArgumentException("snapshot_customer_or_fee_missing");
            }
        }
    }

    private static void assertRealtimeAgentSource(XianyuIngestRequest req) {
        if (req == null || !Boolean.TRUE.equals(req.getAgentPaidConfirmed())) {
            return;
        }
        String source = req.getSource() == null ? "" : req.getSource().trim();
        if (!"im_card".equals(source) && !"im_chat_system".equals(source)) {
            throw new IllegalArgumentException("Agent 快照仅允许实时付款事件来源");
        }
    }

    private static boolean isPaidStatus(Integer status) {
        // Automatic creation is authorized only while the current order is待发货.
        return status != null && status == STATUS_WAIT_SELLER_SHIP;
    }

    private static Map<String, Object> already(RentalOrder exist) {
        Map<String, Object> m = new HashMap<>();
        m.put("created", false);
        m.put("duplicate", true);
        m.put("orderId", exist.getId());
        m.put("orderNo", exist.getOrderNo());
        m.put("message", "已存在，跳过");
        return m;
    }

    private static boolean hasRentalPeriodPlaceholder(RentalOrder order) {
        return order != null && order.getRemark() != null
                && order.getRemark().contains("租期待同步详情");
    }

    private static String removeRentalPeriodPlaceholder(String remark) {
        if (remark == null) return null;
        return remark.replace(" | 租期待同步详情", "")
                .replace("租期待同步详情 | ", "")
                .replace("租期待同步详情", "")
                .trim();
    }

    private static Map<String, Object> manualReview(RentalOrder order, String message) {
        Map<String, Object> result = already(order);
        result.put("enriched", false);
        result.put("requiresManualReview", true);
        result.put("message", message);
        return result;
    }

    private static String joinAddr(XianyuOrderDetail d) {
        StringBuilder sb = new StringBuilder();
        if (d.getProvName() != null) sb.append(d.getProvName());
        if (d.getCityName() != null) sb.append(d.getCityName());
        if (d.getAreaName() != null) sb.append(d.getAreaName());
        if (d.getTownName() != null) sb.append(d.getTownName());
        if (d.getAddress() != null) sb.append(d.getAddress());
        return sb.toString();
    }

    /** 组装入库备注：闲鱼单号 + 地址等；即使 Agent 已带 remark 也会补上地址 */
    private static String buildIngestRemark(XianyuOrderDetail d, XianyuIngestRequest req, String skuText, String addr) {
        StringBuilder remark = new StringBuilder();
        if (req != null && req.getRemark() != null && !req.getRemark().isEmpty()) {
            remark.append(req.getRemark());
        } else {
            remark.append("闲鱼单号: ").append(d.getOrderNo());
            if (skuText != null && !skuText.isEmpty()) remark.append(" | SKU: ").append(skuText);
            if (d.getSellerRemark() != null && !d.getSellerRemark().isEmpty()
                    && !d.getSellerRemark().equals(req != null ? req.getRemark() : null)) {
                remark.append(" | 卖家备注: ").append(d.getSellerRemark());
            }
            if (req != null && req.getBuyerNick() != null && !req.getBuyerNick().isEmpty()) {
                remark.append(" | 买家昵称: ").append(req.getBuyerNick());
            }
        }
        return appendAddressToRemark(remark.toString(), addr);
    }

    private static String appendAddressToRemark(String remark, String addr) {
        String base = remark != null ? remark.trim() : "";
        if (addr == null || addr.trim().isEmpty()) return base;
        String a = addr.trim();
        if (base.contains(a) || base.contains("地址:" + a) || base.contains("地址: " + a)) {
            return base;
        }
        // 已有「地址:」段落则不重复追加
        if (base.contains("地址:")) return base;
        if (base.isEmpty()) return "地址: " + a;
        return base + " | 地址: " + a;
    }

    private String generateOrderNo() {
        String prefix = "AA" + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        String uuid = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        return prefix + uuid;
    }
}
