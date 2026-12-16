package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.config.XianguanjiaProperties;
import com.dji.entity.Platform;
import com.dji.entity.PlatformMerchant;
import com.dji.entity.DepositPlatform;
import com.dji.entity.RentalOrder;
import com.dji.entity.XianguanjiaAccount;
import com.dji.entity.XianguanjiaOrder;
import com.dji.repository.RentalOrderRepository;
import com.dji.repository.XianguanjiaOrderRepository;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 闲管家订单同步（订单拉取 + 快照落库 + 转 ERP 租赁订单）。
 *
 * <p>{@link #applySnapshotFields} 的取值路径已对照官方 OpenAPI 规范核实过（2026-08-16，
 * 见该方法上的详细注释），不是猜的。lease_info（租期/押金/归还物流/验货/提醒）这组字段
 * 闲管家公开响应确实没有透传，取不到就一律留空，不能拿默认值冒充已同步——避免误导运营
 * 做验货/核价决策。</p>
 *
 * <p>与 {@link XianyuOrderIngestService#syncOneSellerOrderToRental} 是同一套设计：
 * 快照表与 ERP 租赁订单分两步，account 级 syncEnabled 控制是否拉快照，
 * ERP 租赁订单由运营在来源订单台账中手动转入。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class XianguanjiaOrderSyncService {

    private final XianguanjiaProperties properties;
    private final XianguanjiaApiClient apiClient;
    private final XianguanjiaAccountService accountService;
    private final XianguanjiaOrderRepository orderRepository;
    private final RentalOrderRepository rentalOrderRepository;
    private final PlatformService platformService;
    private final DefaultCostUserService defaultCostUserService;
    private final NotificationService notificationService;
    private final XianguanjiaSenderAddressService senderAddressService;

    /** 新租赁单冻结默认免押费率与固定费用；保留手工构造测试的兼容性。 */
    @Autowired(required = false)
    private DepositPlatformService depositPlatformService;

    /**
     * 供本系统"发货"表单查询：这张租赁订单如果来自闲管家店铺，返回可选快递公司列表 + 该店铺
     * 维护的发货地址列表；不是闲管家来源返回 null（区分"没有可选项"和"这单跟闲管家无关"）。
     */
    public com.dji.common.vo.XianguanjiaShipOptionsVO resolveShipOptionsForRentalOrder(Long rentalOrderId) {
        XianguanjiaOrder snapshot = orderRepository.findByRentalOrderId(rentalOrderId);
        if (snapshot == null) {
            return null;
        }
        XianguanjiaAccount account = accountService.requireById(snapshot.getAccountId());
        XianguanjiaApiClient.Credential cred = accountService.resolveCredential(account);
        if (cred == null) {
            throw new IllegalStateException("店铺[" + account.getName() + "]未配置 AppKey/AppSecret");
        }
        JsonNode data = apiClient.listExpressCompanies(cred);
        JsonNode list = data != null ? data.path("list") : null;
        List<com.dji.common.vo.XianguanjiaExpressCompanyVO> companies = new java.util.ArrayList<>();
        if (list != null && list.isArray()) {
            for (JsonNode node : list) {
                com.dji.common.vo.XianguanjiaExpressCompanyVO vo = new com.dji.common.vo.XianguanjiaExpressCompanyVO();
                vo.setCode(textOrNull(node, "code"));
                vo.setName(textOrNull(node, "express_name"));
                vo.setAlias(textOrNull(node, "express_alias"));
                vo.setHot(node.path("is_hot").asBoolean(false));
                companies.add(vo);
            }
        }
        com.dji.common.vo.XianguanjiaShipOptionsVO out = new com.dji.common.vo.XianguanjiaShipOptionsVO();
        out.setCompanies(companies);
        out.setAddresses(senderAddressService.listEnabledByAccount(account.getId()));
        return out;
    }

    public XianguanjiaOrder requireByOrderNo(String orderNo) {
        XianguanjiaOrder snapshot = orderRepository.findByOrderNo(orderNo);
        if (snapshot == null) {
            throw new IllegalArgumentException("闲管家订单不存在（orderNo=" + orderNo + "）");
        }
        return snapshot;
    }

    /**
     * 去程发货（仓库 → 买家）。归还物流走闲鱼官方 lease_info，这个接口管不到，见类注释。
     *
     * <p>2026-08-16 联调确认（OpenAPI Specification）："订单物流发货"接口 order_no/waybill_no/
     * express_code/express_name 全部必填，express_code 必须是闲管家"查询快递公司"接口给的正式
     * 编码，不能随便填字符串。所以有真实运单号时，expressCode/expressName 不能是空——调用方
     * （本系统发货表单）必须先让运营选好快递公司再传进来，这里不做兜底，避免拿假编码骗过校验、
     * 实际发货失败或闲鱼那边查不到物流。</p>
     *
     * <p>没有真实运单号（比如同城直送、手递手，本系统"发货单号"允许留空）时，改走"无需物流发货"
     * （仅推进订单状态），不能因为凑不出 express_code/express_name 就直接报错卡住整个发货流程。</p>
     *
     * <p>寄件人信息（senderAddressId）：闲管家不传寄件信息时会去查商家在闲管家后台配的默认发货
     * 地址，没配就直接报错（code=100001）。与其依赖运营记得去闲管家后台配、且只能配一个默认地址，
     * 这里如果调用方传了本系统地址库里的地址，就把 ship_name/ship_mobile/ship_prov_name/
     * ship_city_name/ship_area_name/ship_address 一并带上，不依赖闲管家后台配置；
     * 没传（比如该店铺还没在本系统配任何地址）就不带这几个字段，退回闲管家后台默认地址那条路，
     * 保持向后兼容。</p>
     */
    /** Scan reservation is already durable; remote effects must not sit in a rollback-able DB transaction. */
    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public void shipForScan(String orderNo, String expressCode, String expressName, String waybillNo, Long senderAddressId) {
        ship(orderNo, expressCode, expressName, waybillNo, senderAddressId);
    }

    /** Local-only configuration/address gate, before a journal begins irreversible work. */
    public void preflightShipForScan(String orderNo, String expressCode, String expressName, String waybillNo, Long senderAddressId) {
        XianguanjiaOrder snapshot = requireByOrderNo(orderNo);
        XianguanjiaAccount account = accountService.requireById(snapshot.getAccountId());
        if (accountService.resolveCredential(account) == null) throw new IllegalArgumentException("店铺缺少发货凭证配置");
        if (StringUtils.hasText(waybillNo) && (!StringUtils.hasText(expressCode) || !StringUtils.hasText(expressName))) {
            throw new IllegalArgumentException("请选择闲管家快递公司");
        }
        if (senderAddressId != null) {
            com.dji.entity.XianguanjiaSenderAddress address = senderAddressService.requireById(senderAddressId);
            if (!java.util.Objects.equals(address.getAccountId(), account.getId()) || !Boolean.TRUE.equals(address.getEnabled())) {
                throw new IllegalArgumentException("发货地址不属于该店铺或未启用");
            }
        }
    }

    @Transactional(propagation = Propagation.SUPPORTS)
    public void ship(String orderNo, String expressCode, String expressName, String waybillNo, Long senderAddressId) {
        XianguanjiaOrder snapshot = requireByOrderNo(orderNo);
        XianguanjiaAccount account = accountService.requireById(snapshot.getAccountId());
        XianguanjiaApiClient.Credential cred = accountService.resolveCredential(account);
        if (cred == null) {
            throw new IllegalStateException("店铺[" + account.getName() + "]未配置 AppKey/AppSecret");
        }

        if (StringUtils.hasText(waybillNo)) {
            if (!StringUtils.hasText(expressCode) || !StringUtils.hasText(expressName)) {
                throw new IllegalArgumentException("填了运单号就必须选择快递公司（闲管家发货接口强制要求，不能留空）");
            }
            Map<String, Object> shipRequest = new LinkedHashMap<>();
            shipRequest.put("order_no", orderNo);
            shipRequest.put("express_code", expressCode);
            shipRequest.put("express_name", expressName);
            shipRequest.put("waybill_no", waybillNo);
            if (senderAddressId != null) {
                com.dji.entity.XianguanjiaSenderAddress senderAddress = senderAddressService.requireById(senderAddressId);
                shipRequest.put("ship_name", senderAddress.getContactName());
                shipRequest.put("ship_mobile", senderAddress.getContactMobile());
                shipRequest.put("ship_prov_name", senderAddress.getProvName());
                shipRequest.put("ship_city_name", senderAddress.getCityName());
                shipRequest.put("ship_area_name", senderAddress.getAreaName());
                shipRequest.put("ship_address", senderAddress.getAddress());
            }
            apiClient.orderShip(cred, shipRequest);

            snapshot.setOutboundExpressCode(expressCode);
            snapshot.setOutboundExpressName(expressName);
            snapshot.setOutboundWaybillNo(waybillNo);
        } else {
            // 没有真实运单号：走"无需物流发货"，只推进闲鱼订单状态，不冒充有真实物流
            apiClient.orderDummySend(cred, orderNo);
            snapshot.setOutboundExpressCode(null);
            snapshot.setOutboundExpressName("无需物流发货");
            snapshot.setOutboundWaybillNo(null);
        }
        snapshot.setOutboundShipTime(LocalDateTime.now());
        orderRepository.updateById(snapshot);
    }

    /** 拉取单个店铺的订单列表，upsert 到 xianguanjia_order 快照表（幂等，按 orderNo）。 */
    @Transactional
    public Map<String, Object> syncAccountSnapshots(XianguanjiaAccount account) {
        Map<String, Object> result = new HashMap<>();
        XianguanjiaApiClient.Credential cred = accountService.resolveCredential(account);
        if (cred == null) {
            result.put("success", false);
            result.put("message", "店铺未配置 AppKey/AppSecret");
            return result;
        }
        int upserted = 0;
        int created = 0;
        int updated = 0;
        int pageNo = 1;
        int pageSize = properties.getPageSize();
        try {
            while (pageNo <= properties.getMaxPages()) {
                JsonNode data = apiClient.orderList(cred, pageNo, pageSize, null);
                JsonNode list = data != null ? data.path("list") : null;
                if (list == null || !list.isArray() || list.isEmpty()) {
                    break;
                }
                for (JsonNode node : list) {
                    boolean isNew = upsertSnapshot(account, node);
                    upserted++;
                    if (isNew) created++; else updated++;
                }
                // 官方响应分页字段叫 count，不是 total
                int total = data.path("count").asInt(0);
                if (list.size() < pageSize || (total > 0 && pageNo * pageSize >= total)) {
                    break;
                }
                pageNo++;
            }
            result.put("success", true);
            result.put("upserted", upserted);
            result.put("created", created);
            result.put("updated", updated);
            accountService.recordSyncResult(account.getId(), true,
                    String.format("upserted=%d, created=%d, updated=%d", upserted, created, updated));
        } catch (Exception e) {
            log.error("闲管家店铺[{}]订单同步失败: {}", account.getName(), e.getMessage());
            result.put("success", false);
            result.put("message", e.getMessage());
            accountService.recordSyncResult(account.getId(), false, e.getMessage());
        }
        return result;
    }

    private boolean upsertSnapshot(XianguanjiaAccount account, JsonNode node) {
        String orderNo = node.path("order_no").asText(null);
        if (!StringUtils.hasText(orderNo)) {
            log.warn("闲管家订单快照缺少 order_no，跳过：{}", node);
            return false;
        }
        XianguanjiaOrder existing = orderRepository.findAnyByOrderNo(orderNo);
        if (existing != null && Boolean.TRUE.equals(existing.getDeleteStatus())) {
            if (orderRepository.restoreDeletedById(existing.getId()) != 1) {
                throw new IllegalStateException("闲管家订单快照恢复失败，请重试");
            }
            existing.setDeleteStatus(false);
            existing.setRentalOrderId(null);
        }
        boolean isNew = existing == null;
        XianguanjiaOrder snapshot = isNew ? new XianguanjiaOrder() : existing;
        snapshot.setOrderNo(orderNo);
        snapshot.setAccountId(account.getId());
        snapshot.setAccountName(account.getName());
        applySnapshotFields(snapshot, node);
        snapshot.setRawPayload(node.toString());
        snapshot.setLastSyncTime(LocalDateTime.now());
        if (isNew) {
            orderRepository.insert(snapshot);
        } else {
            orderRepository.updateById(snapshot);
        }
        return isNew;
    }

    /**
     * 2026-08-16 联调确认：字段路径已对照官方 OpenAPI 规范（Apifox「查询订单列表」接口页面
     * 的"生成代码 → OpenAPI Specification"）核实过，不再是猜测。跟最早的猜测版本比，
     * 主要出入：商品信息（item_id/outer_id/sku_text/title/封面图）全部嵌套在 goods 对象下，
     * 不是跟订单字段平铺在一起；收货地址是省市区街道+详细地址 5 个字段分开给的，没有单个
     * receiver_address；发货时间字段叫 consign_time，不是 ship_time；金额单位是分，
     * parseYuan 已经做了 /100。
     *
     * <p>响应里还有 pay_no（支付宝交易号）、seller_remark（卖家备注）、cancel_reason/cancel_time、
     * refund_amount、is_privacy 等字段尚未落列；update_time 已落为 source_update_time 用于还原上游顺序。
     * 其余字段需要时仍可从 rawPayload 追溯后再补迁移。</p>
     */
    private void applySnapshotFields(XianguanjiaOrder snapshot, JsonNode node) {
        snapshot.setOrderStatus(node.path("order_status").isMissingNode() ? null : node.path("order_status").asInt());
        snapshot.setOrderTime(parseEpochSeconds(node.path("order_time")));
        // 闲管家 order/list 默认以 update_time 从新到旧返回；保存该业务时间而非本地同步时间。
        snapshot.setSourceUpdateTime(parseEpochSeconds(node.path("update_time")));
        snapshot.setTotalAmount(parseYuan(node.path("total_amount")));
        snapshot.setPayAmount(parseYuan(node.path("pay_amount")));
        snapshot.setPayTime(parseEpochSeconds(node.path("pay_time")));
        snapshot.setRefundStatus(node.path("refund_status").isMissingNode() ? null : node.path("refund_status").asInt());
        // 收货信息仅"待发货"状态才会返回，其余状态这几个字段会是空——属正常情况，不是同步失败
        snapshot.setReceiverName(textOrNull(node, "receiver_name"));
        snapshot.setReceiverMobile(textOrNull(node, "receiver_mobile"));
        snapshot.setReceiverAddress(joinAddress(node));
        snapshot.setBuyerEid(textOrNull(node, "buyer_eid"));
        snapshot.setBuyerNick(textOrNull(node, "buyer_nick"));
        snapshot.setSellerEid(textOrNull(node, "seller_eid"));
        snapshot.setSellerName(textOrNull(node, "seller_name"));

        JsonNode goods = node.path("goods");
        snapshot.setItemId(textOrNull(goods, "item_id"));
        snapshot.setOuterId(textOrNull(goods, "outer_id"));
        snapshot.setSkuText(textOrNull(goods, "sku_text"));
        snapshot.setTitle(textOrNull(goods, "title"));
        JsonNode images = goods.path("images");
        snapshot.setCoverImageUrl(images.isArray() && images.size() > 0 ? images.get(0).asText(null) : null);

        snapshot.setOutboundExpressCode(textOrNull(node, "express_code"));
        snapshot.setOutboundExpressName(textOrNull(node, "express_name"));
        snapshot.setOutboundWaybillNo(textOrNull(node, "waybill_no"));
        snapshot.setOutboundShipTime(parseEpochSeconds(node.path("consign_time")));
        // lease_info / 归还物流 / 验货 / 提醒归还字段：闲管家公开响应目前未透传，见类注释，保持空。
    }

    /** 官方响应把收货地址拆成省/市/区/街道/详细地址 5 段，这里拼回人可读的一整行。 */
    private static String joinAddress(JsonNode node) {
        StringBuilder sb = new StringBuilder();
        for (String field : new String[]{"prov_name", "city_name", "area_name", "town_name", "address"}) {
            String v = textOrNull(node, field);
            if (v != null) sb.append(v);
        }
        return sb.length() > 0 ? sb.toString() : null;
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode v = node.path(field);
        return v.isMissingNode() || v.isNull() ? null : v.asText(null);
    }

    private static BigDecimal parseYuan(JsonNode centNode) {
        if (centNode == null || centNode.isMissingNode() || centNode.isNull()) return null;
        return BigDecimal.valueOf(centNode.asLong(0)).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
    }

    private static LocalDateTime parseEpochSeconds(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) return null;
        long v = node.asLong(0);
        if (v <= 0) return null;
        // 闲管家常见返回是秒级时间戳；如果实测是毫秒级，这里需要改成 v/1000。
        return LocalDateTime.ofInstant(Instant.ofEpochSecond(v), ZoneId.systemDefault());
    }

    /** 手动触发单个店铺同步（不受 syncEnabled 定时开关限制，只要求店铺未停用）。 */
    public Map<String, Object> syncAccountById(Long accountId) {
        XianguanjiaAccount account = accountService.requireById(accountId);
        if (!Boolean.TRUE.equals(account.getEnabled())) {
            throw new IllegalArgumentException("店铺[" + account.getName() + "]已停用");
        }
        // 来源同步和 ERP 转单是两个独立动作。这里永远只写本地来源快照，
        // 不能因遗留 autoSyncRentalEnabled 字段而创建 ERP 租赁订单。
        return syncAccountSnapshots(account);
    }

    /** 手动批量同步所有未停用店铺（单店铺失败不影响其它店铺）。 */
    public Map<String, Object> syncAllEnabledAccounts() {
        List<XianguanjiaAccount> accounts = accountService.listEnabledAccounts();
        List<Map<String, Object>> details = new java.util.ArrayList<>();
        int success = 0, failed = 0;
        for (XianguanjiaAccount account : accounts) {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("accountId", account.getId());
            detail.put("accountName", account.getName());
            try {
                Map<String, Object> r = syncAccountById(account.getId());
                boolean ok = Boolean.TRUE.equals(r.get("success"));
                detail.putAll(r);
                if (ok) success++; else failed++;
            } catch (Exception e) {
                failed++;
                detail.put("success", false);
                detail.put("message", e.getMessage());
                log.error("批量同步闲管家店铺失败（店铺={}）: {}", account.getName(), e.getMessage());
            }
            details.add(detail);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", accounts.size());
        out.put("success", success);
        out.put("failed", failed);
        out.put("accounts", details);
        return out;
    }

    /**
     * 遗留内部入口：转单必须走 SourceOrderImportCoordinatorService 的预览/确认流程。
     * 保留方法签名仅为兼容旧编译依赖，拒绝任何绕过人工勾选与字段确认的写入。
     */
    @Deprecated
    public Map<String, Object> convertForAccounts(List<Long> accountIds) {
        throw new IllegalStateException("来源订单转入必须在台账中勾选订单并完成字段确认");
    }

    /**
     * 把闲管家订单快照批量同步为本地租赁订单（状态=待确认），供前端"勾选同步/全部同步"用。
     *
     * <p>跟 {@link XianyuOrderIngestService#syncSellerOrdersToRental} 是同一套设计，字段口径
     * 也刻意保持一致（created/skipped/failed/failures），前端"卖家订单模块"那套交互可以原样照抄。</p>
     *
     * @param orderNos 指定要同步的闲管家订单号（orderNo）列表；为空且 syncAll=false 时报错
     * @param syncAll  为 true 时忽略 orderNos，同步所有尚未关联租赁订单的快照
     */
    /** 闲鱼订单状态：已退款/已关闭，这两种不用同步成租赁单——压根没成交或钱已经退回去了 */
    private static final java.util.Set<Integer> NOT_SYNCABLE_ORDER_STATUS = java.util.Collections.unmodifiableSet(new java.util.HashSet<>(java.util.Arrays.asList(23, 24)));

    public Map<String, Object> syncOrdersToRental(List<String> orderNos, boolean syncAll) {
        List<XianguanjiaOrder> targets;
        if (syncAll) {
            targets = orderRepository.selectList(
                    new LambdaQueryWrapper<XianguanjiaOrder>().isNull(XianguanjiaOrder::getRentalOrderId));
        } else {
            if (orderNos == null || orderNos.isEmpty()) {
                throw new IllegalArgumentException("请选择需要同步的订单，或选择“全部同步”");
            }
            targets = orderRepository.selectList(
                    new LambdaQueryWrapper<XianguanjiaOrder>().in(XianguanjiaOrder::getOrderNo, orderNos));
        }

        int created = 0;
        int skipped = 0;
        int failed = 0;
        List<Map<String, Object>> failures = new java.util.ArrayList<>();
        for (XianguanjiaOrder snapshot : targets) {
            try {
                Map<String, Object> r = convertOneToRental(snapshot.getId());
                if (Boolean.TRUE.equals(r.get("created"))) {
                    created++;
                } else {
                    skipped++;
                }
            } catch (Exception e) {
                failed++;
                Map<String, Object> failure = new LinkedHashMap<>();
                failure.put("orderNo", snapshot.getOrderNo());
                failure.put("message", e.getMessage());
                failures.add(failure);
                log.warn("闲管家订单批量同步至租赁订单失败 orderNo={}: {}", snapshot.getOrderNo(), e.getMessage());
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("created", created);
        out.put("skipped", skipped);
        out.put("failed", failed);
        out.put("failures", failures);
        return out;
    }

    /** 单笔快照转租赁订单，独立事务，单笔失败不影响其它订单。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Map<String, Object> convertOneToRental(final Long snapshotId) {
        XianguanjiaOrder snapshot = orderRepository.selectById(snapshotId);
        if (snapshot == null || snapshot.getAccountId() == null) {
            return convertOneToRentalLocked(snapshotId);
        }
        return SourceAccountLockManager.shared().withXianguanjiaLock(snapshot.getAccountId(), new java.util.function.Supplier<Map<String, Object>>() {
            @Override public Map<String, Object> get() { return convertOneToRentalLocked(snapshotId); }
        });
    }

    private Map<String, Object> convertOneToRentalLocked(Long snapshotId) {
        Map<String, Object> result = new HashMap<>();
        XianguanjiaOrder snapshot = orderRepository.selectById(snapshotId);
        if (snapshot == null) {
            result.put("created", false);
            result.put("message", "订单快照不存在");
            return result;
        }
        if (snapshot.getRentalOrderId() != null) {
            result.put("created", false);
            result.put("message", "已关联租赁订单");
            result.put("orderId", snapshot.getRentalOrderId());
            return result;
        }
        if (NOT_SYNCABLE_ORDER_STATUS.contains(snapshot.getOrderStatus())) {
            result.put("created", false);
            result.put("message", "闲鱼订单状态为已退款/已关闭，不同步为租赁订单");
            return result;
        }
        // Even an already-created ERP order must be verified against the current source shop's
        // authoritative merchant snapshot before it is linked.  This prevents two sources with the
        // same external order number from silently sharing a settlement owner.
        PlatformMerchant sourceMerchant = resolveAccountMerchant(snapshot.getAccountId());
        RentalOrder exist = rentalOrderRepository.selectOne(
                new LambdaQueryWrapper<RentalOrder>().eq(RentalOrder::getOrderNo, snapshot.getOrderNo()).last("limit 1"));
        if (exist != null) {
            requireExistingOrderMatchesSourceMerchant(exist, sourceMerchant);
            snapshot.setRentalOrderId(exist.getId());
            orderRepository.updateById(snapshot);
            result.put("created", false);
            result.put("message", "租赁订单已存在，已补齐关联");
            result.put("orderId", exist.getId());
            return result;
        }

        RentalOrder order = new RentalOrder();
        order.setOrderNo(snapshot.getOrderNo());
        boolean hasReceiverName = StringUtils.hasText(snapshot.getReceiverName());
        boolean hasReceiverMobile = StringUtils.hasText(snapshot.getReceiverMobile());
        String customerName = hasReceiverName ? snapshot.getReceiverName().trim()
                : StringUtils.hasText(snapshot.getBuyerNick()) ? snapshot.getBuyerNick().trim() : "闲鱼买家";
        order.setCustomerName(customerName);
        order.setCustomerMobile(hasReceiverMobile ? snapshot.getReceiverMobile().trim() : "00000000000");
        order.setSourceShopName(snapshot.getAccountName());
        order.setXianyuBuyerNick(snapshot.getBuyerNick());
        order.setStatus("PENDING");
        order.setDepositStatus("PENDING");
        order.setDepositType("CASH");
        order.setPickupMethod(RentalOrderService.PICKUP_METHOD_EXPRESS);
        // 来源自动转入默认邮寄，必须在直接写库前补齐统一的 2/2 时效。
        order.setSendEstimateDays(RentalOrderService.defaultEstimateDays(order.getPickupMethod()));
        order.setReturnEstimateDays(RentalOrderService.defaultEstimateDays(order.getPickupMethod()));
        order.setTotalRentalFee(snapshot.getPayAmount() != null ? snapshot.getPayAmount()
                : (snapshot.getTotalAmount() != null ? snapshot.getTotalAmount() : BigDecimal.ZERO));
        order.setCoverImageUrl(snapshot.getCoverImageUrl());
        // 未确认设备：占位 0，名称留空，运营人工绑机（跟闲鱼卖家订单同步口径一致）
        order.setEquipmentId(0L);

        // lease_info（租期）闲管家公开响应暂未透传，见类注释；先占位当天，运营确认后再改。
        LocalDate start = snapshot.getLeaseStartTime() != null ? snapshot.getLeaseStartTime().toLocalDate() : LocalDate.now();
        LocalDate end = snapshot.getLeaseEndTime() != null ? snapshot.getLeaseEndTime().toLocalDate() : start;
        order.setStartDate(start);
        order.setEndDate(end);
        order.setRentalDays(snapshot.getLeaseDays() != null ? snapshot.getLeaseDays()
                : (int) (end.toEpochDay() - start.toEpochDay()) + 1);

        StringBuilder remark = new StringBuilder("闲管家订单同步：").append(snapshot.getAccountName());
        if (StringUtils.hasText(snapshot.getTitle())) {
            remark.append(" | ").append(snapshot.getTitle().trim());
        }
        if (StringUtils.hasText(snapshot.getReceiverAddress())) {
            remark.append(" | 收货地址：").append(snapshot.getReceiverAddress().trim());
        }
        remark.append(" | 租期待人工核实（闲管家开放接口暂未透传 lease_info）");
        order.setRemark(remark.toString());

        applyOperationMerchant(order, sourceMerchant);
        applyDefaultDepositPlatformSnapshot(order);
        applyNonPlatformDefaultCostBinding(order);

        try {
            rentalOrderRepository.insert(order);
        } catch (DuplicateKeyException e) {
            RentalOrder raced = rentalOrderRepository.selectOne(
                    new LambdaQueryWrapper<RentalOrder>().eq(RentalOrder::getOrderNo, order.getOrderNo()).last("limit 1"));
            if (raced != null) {
                requireExistingOrderMatchesSourceMerchant(raced, sourceMerchant);
                snapshot.setRentalOrderId(raced.getId());
                orderRepository.updateById(snapshot);
                result.put("created", false);
                result.put("message", "并发写入，已补齐关联");
                result.put("orderId", raced.getId());
                return result;
            }
            throw e;
        }
        snapshot.setRentalOrderId(order.getId());
        orderRepository.updateById(snapshot);

        notificationService.notifyXianyuIngestNeedsAttention(order, true, true);

        result.put("created", true);
        result.put("orderId", order.getId());
        result.put("orderNo", order.getOrderNo());
        return result;
    }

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

    /** 闲管家来源的运营收入/软件费归属必须取来源店铺绑定的运营商户。 */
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

    private PlatformMerchant resolveAccountMerchant(Long accountId) {
        if (accountId == null) throw new IllegalStateException("闲管家订单未关联来源店铺，无法转为租赁订单");
        XianguanjiaAccount account = accountService.requireById(accountId);
        if (account.getPlatformMerchantId() == null) {
            throw new IllegalStateException("闲管家店铺[" + account.getName() + "]未关联运营商户");
        }
        PlatformMerchant merchant = platformService.getMerchantById(account.getPlatformMerchantId());
        if (merchant == null) {
            throw new IllegalStateException("闲管家店铺[" + account.getName() + "]关联的运营商户不存在或已停用");
        }
        return merchant;
    }

    private void applyOperationMerchant(RentalOrder order, PlatformMerchant merchant) {
        Platform parent = platformService.getById(merchant.getPlatformId());
        if (parent == null) throw new IllegalStateException("运营商户所属平台不存在");
        order.setPlatformId(parent.getId());
        order.setPlatformName(parent.getName());
        order.setPlatformMerchantId(merchant.getId());
        order.setPlatformMerchantName(merchant.getName());
        order.setPlatformFeeRate(merchant.getFeeRate());
        order.setIncomeUserId(merchant.getOwnerUserId());
        order.setSoftwareFeeUserId(merchant.getOwnerUserId());
    }

    void applyDefaultDepositPlatformSnapshot(RentalOrder order) {
        if (order == null || order.getDepositPlatformId() != null || depositPlatformService == null) return;
        DepositPlatform platform = depositPlatformService.findDefault();
        if (platform == null || Boolean.TRUE.equals(platform.getDeleteStatus())) return;
        order.setDepositPlatformId(platform.getId());
        order.setDepositPlatformName(platform.getName());
        order.setDepositFeeRate(platform.getFeeRate());
        order.setDepositFixedFee(platform.getFixedFee() == null
                ? BigDecimal.ZERO.setScale(3, RoundingMode.HALF_UP) : platform.getFixedFee());
    }

    /** 非运营平台成本仍沿用原有默认归属，不覆盖商户冻结的收入/软件费归属。 */
    private void applyNonPlatformDefaultCostBinding(RentalOrder order) {
        Long uid = defaultCostUserService.requireActiveDefaultUserId();
        order.setCreateUser(uid);
        order.setExpressUserId(uid);
        order.setDepositFeeUserId(uid);
        order.setPromoterCommissionUserId(null);
    }
}
