package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.common.dto.xianyu.seller.NormalizedSoldOrder;
import com.dji.common.dto.xianyu.seller.SoldOrderDetailPriceVO;
import com.dji.common.dto.xianyu.seller.SoldOrderCommonData;
import com.dji.common.dto.xianyu.seller.SoldOrderDetailModule;
import com.dji.common.dto.xianyu.seller.SoldOrderDetailResponse;
import com.dji.common.dto.xianyu.seller.SoldOrderItem;
import com.dji.common.dto.xianyu.seller.SoldOrderListModule;
import com.dji.common.dto.xianyu.seller.SoldOrderListResponse;
import com.dji.common.dto.xianyu.seller.SoldOrderPriceInfo;
import com.dji.config.XianyuSellerProperties;
import com.dji.entity.RentalOrder;
import com.dji.entity.XianyuSellerAccount;
import com.dji.entity.XianyuSellerOrder;
import com.dji.repository.RentalOrderRepository;
import com.dji.repository.XianyuSellerOrderRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 闲鱼卖家订单服务（只读拉取卖家中心 Mtop 接口）。
 *
 * <p>仅读取订单，不执行发货/退款/取消/改价等写操作。同步到本地快照表时按 order_id 幂等。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class XianyuSellerOrderService {

    private static final Pattern RENTAL_PERIOD_PATTERN = Pattern.compile(
            "租期\\s*(\\d+)\\s*天\\s*[·•]?\\s*(\\d{1,2})月(\\d{1,2})日\\s*至\\s*(\\d{1,2})月(\\d{1,2})日");
    /** 只接受详情账单中明确标注为运费的条目，禁止依金额差额或商品文案猜测。 */
    private static final Pattern SHIPPING_BILL_TITLE_PATTERN = Pattern.compile(
            "^(?:运费|邮费|快递费|配送费)(?:[：:（(].*)?$");

    /** 关闭、取消类终态订单不参与实时展示和同步。 */
    private static final String[] EXCLUDED_STATUS_KEYWORDS = {
            "交易关闭", "订单关闭", "已关闭", "交易取消", "订单取消", "已取消"
    };

    /** 商品标题命中以下关键字之一才视为云台相机租赁订单，才需要同步 */
    private static final String[] TITLE_KEYWORDS = {"大疆", "DJI", "Pocket", "影石", "免押"};

    private final XianyuSellerMtopClient mtopClient;
    private final XianyuSellerProperties properties;
    private final ObjectMapper objectMapper;
    private final XianyuSellerOrderRepository sellerOrderRepository;
    private final RentalOrderRepository rentalOrderRepository;
    private final XianyuSellerOrderLinkService xianyuSellerOrderLinkService;

    @org.springframework.beans.factory.annotation.Autowired
    private com.dji.service.storagecard.CardSellerSync cardSync;

    /** 卖家中心 Cookie 是否已配置（供入库管线预检） */
    public boolean isCookieConfigured() {
        return mtopClient.isCookieConfigured();
    }

    /**
     * 拉取一页卖家订单（只读）。
     *
     * @param pageNumber       页码，从 1 开始
     * @param queryCode        ALL / NOT_SHIP，空则用默认值
     * @param rowsPerPage      每页条数，空则用默认值
     * @param orderIds         指定订单号，可为 null
     * @param orderSearchParam 高级搜索参数，可为 null（默认 {}）
     */
    public SoldOrderListResponse getSoldOrders(int pageNumber, String queryCode,
                                               Integer rowsPerPage, String orderIds,
                                               String orderSearchParam) {
        int page = Math.max(1, pageNumber);
        String qc = (queryCode == null || queryCode.trim().isEmpty())
                ? properties.getDefaultQueryCode() : queryCode.trim();

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("pageNumber", page);
        data.put("rowsPerPage", rowsPerPage != null && rowsPerPage > 0
                ? rowsPerPage : properties.getRowsPerPage());
        data.put("orderIds", orderIds != null ? orderIds : "");
        data.put("queryCode", qc);
        data.put("orderSearchParam", orderSearchParam != null ? orderSearchParam : "{}");

        JsonNode raw = execute(XianyuSellerMtopClient.API_SOLD_LIST, data);
        JsonNode dataNode = raw != null ? raw.get("data") : null;
        SoldOrderListResponse response = dataNode == null || dataNode.isNull()
                ? new SoldOrderListResponse()
                : objectMapper.convertValue(dataNode, SoldOrderListResponse.class);
        response.setRaw(dataNode);
        return response;
    }

    /**
     * 拉取并过滤一页可处理的租赁订单，供“实时查看闲鱼订单”使用。
     * 与同步入库共用同一套状态排除和商品标题关键字规则，避免实时列表展示
     * 交易关闭/取消或无关商品。
     */
    public SoldOrderListResponse getRelevantSoldOrders(int pageNumber, String queryCode,
                                                       Integer rowsPerPage, String orderIds,
                                                       String orderSearchParam) {
        return filterRelevantSoldOrders(
                getSoldOrders(pageNumber, queryCode, rowsPerPage, orderIds, orderSearchParam));
    }

    public SoldOrderListResponse getRelevantSoldOrders(XianyuSellerAccount account, int pageNumber,
                                                       String queryCode, Integer rowsPerPage,
                                                       String orderIds, String orderSearchParam) {
        return filterRelevantSoldOrders(
                getSoldOrders(account, pageNumber, queryCode, rowsPerPage, orderIds, orderSearchParam));
    }

    SoldOrderListResponse filterRelevantSoldOrders(SoldOrderListResponse response) {
        if (response == null || response.getModule() == null) {
            return response;
        }
        SoldOrderListModule module = response.getModule();
        List<SoldOrderItem> items = module.getItems();
        if (items == null || items.isEmpty()) {
            module.setMatchedCount(0);
            module.setFilteredCount(0);
            return response;
        }

        JsonNode rawModule = response.getRaw() != null ? response.getRaw().path("module") : null;
        JsonNode rawItems = rawModule != null && rawModule.isObject()
                ? rawModule.path("items") : null;
        List<SoldOrderItem> matched = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            SoldOrderItem item = items.get(i);
            JsonNode rawItem = rawItems != null && rawItems.isArray() && i < rawItems.size()
                    ? rawItems.get(i) : null;
            NormalizedSoldOrder normalized = normalizeSoldOrder(item, rawItem);
            if (isRelevantRentalOrder(normalized)) {
                matched.add(item);
            }
        }
        module.setItems(matched);
        module.setMatchedCount(matched.size());
        module.setFilteredCount(items.size() - matched.size());
        return response;
    }

    /**
     * 拉取卖家订单详情（只读）。
     *
     * @param tid 闲鱼订单号
     */
    public SoldOrderDetailResponse getSoldOrderDetail(String tid) {
        if (tid == null || tid.trim().isEmpty()) {
            throw new IllegalArgumentException("tid（闲鱼订单号）不能为空");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("tid", tid.trim());

        JsonNode raw = execute(XianyuSellerMtopClient.API_SOLD_DETAIL, data);
        JsonNode dataNode = raw != null ? raw.get("data") : null;
        SoldOrderDetailResponse response = dataNode == null || dataNode.isNull()
                ? new SoldOrderDetailResponse()
                : objectMapper.convertValue(dataNode, SoldOrderDetailResponse.class);
        response.setRaw(dataNode);
        return response;
    }

    /**
     * 全量翻页拉取卖家订单（含双上限保护，防止异常响应无限翻页）。
     *
     * @return 每项包含类型化对象与原始 JsonNode
     */
    public List<SoldOrderEntry> getAllSoldOrders(String queryCode, int maxPages, int maxOrders) {
        int pages = maxPages > 0 ? maxPages : properties.getMaxPages();
        int cap = maxOrders > 0 ? maxOrders : properties.getMaxOrders();

        List<SoldOrderEntry> merged = new ArrayList<>();
        for (int page = 1; page <= pages; page++) {
            SoldOrderListResponse response = getSoldOrders(page, queryCode, null, null, null);
            SoldOrderListModule module = response.getModule();
            List<SoldOrderItem> items = module != null ? module.getItems() : null;
            if (items == null || items.isEmpty()) {
                break;
            }
            JsonNode rawModule = response.getRaw() != null ? response.getRaw().path("module") : null;
            JsonNode rawItems = rawModule != null && rawModule.isObject()
                    ? rawModule.path("items") : null;
            for (int i = 0; i < items.size(); i++) {
                if (merged.size() >= cap) {
                    log.info("闲鱼卖家订单全量拉取达到 maxOrders={} 上限，提前停止", cap);
                    return merged;
                }
                SoldOrderItem item = items.get(i);
                if (item == null || item.getCommonData() == null
                        || isBlank(item.getCommonData().getOrderId())) {
                    continue;
                }
                JsonNode rawItem = rawItems != null && rawItems.isArray() && i < rawItems.size()
                        ? rawItems.get(i) : null;
                merged.add(new SoldOrderEntry(item, rawItem));
            }
            if (!response.isNextPage()) {
                break;
            }
            if (page >= pages) {
                log.info("闲鱼卖家订单全量拉取达到 maxPages={} 上限，提前停止", pages);
            }
        }
        return merged;
    }

    /**
     * 标准化卖家订单列表项（纯转换，不请求网络）。
     * 金额优先级：totalPrice → confirmFee → auctionPrice。
     */
    public NormalizedSoldOrder normalizeSoldOrder(SoldOrderItem item, JsonNode rawItem) {
        NormalizedSoldOrder n = new NormalizedSoldOrder();
        SoldOrderCommonData common = item != null ? item.getCommonData() : null;
        if (common != null) {
            n.setOrderId(common.getOrderId());
            n.setItemId(common.getItemId());
            n.setOrderStatus(common.getOrderStatus());
            n.setCreatedAt(common.getCreateTime());
            n.setPaidAt(common.getPaySuccessTime());
            n.setConsignAt(common.getConsignTime());
            n.setCompletedAt(common.getFinishTime());
        }
        if (item != null && item.getBuyerInfoVO() != null) {
            n.setBuyerId(item.getBuyerInfoVO().getBuyerId());
            n.setBuyerNick(item.getBuyerInfoVO().getUserNick());
            n.setReceiverName(item.getBuyerInfoVO().getName());
            n.setReceiverMobile(item.getBuyerInfoVO().getPhone());
            n.setReceiverAddress(item.getBuyerInfoVO().getAddress());
            n.setReceiverInfoMasked("true".equalsIgnoreCase(item.getBuyerInfoVO().getIsPrivacy()));
        }
        SoldOrderPriceInfo price = item != null ? item.getPriceVO() : null;
        if (price != null) {
            n.setAmount(firstAmount(price.getTotalPrice(), price.getConfirmFee(), price.getAuctionPrice()));
            applyAmountBreakdown(n, n.getAmount(), toBigDecimal(price.getPostFee()),
                    toBigDecimal(price.getPostFee()) == null ? "闲鱼列表未返回可验证运费" : "闲鱼列表 postFee");
            if (n.getQuantity() == null) {
                n.setQuantity(parseInt(price.getBuyNum()));
            }
        }
        n.setGoodsTitle(extractTitle(rawItem));
        if (n.getQuantity() == null) {
            n.setQuantity(extractQuantity(rawItem));
        }
        if (item != null && item.getItemVO() != null && !isBlank(item.getItemVO().getItemPicUrl())) {
            n.setGoodsImageUrl(item.getItemVO().getItemPicUrl());
        }
        n.setRawPayload(rawItem);
        return n;
    }

    /**
     * 标准化卖家订单详情（纯转换）。
     */
    public NormalizedSoldOrder normalizeSoldOrderDetail(SoldOrderDetailResponse detail, JsonNode rawDetail) {
        NormalizedSoldOrder n = new NormalizedSoldOrder();
        SoldOrderDetailModule module = detail != null ? detail.getModule() : null;
        if (module != null) {
            if (module.getMerchantBuyerVO() != null) {
                n.setBuyerNick(module.getMerchantBuyerVO().getUserNick());
            }
            if (module.getMerchantCommonData() != null) {
                n.setCreatedAt(module.getMerchantCommonData().getCreateTime());
                n.setPaidAt(module.getMerchantCommonData().getPaySuccessTime());
                n.setConsignAt(module.getMerchantCommonData().getConsignTime());
            }
            if (module.getMerchantItemVO() != null) {
                n.setGoodsTitle(module.getMerchantItemVO().getTitle());
            }
            if (module.getMerchantPriceVO() != null) {
                n.setAmount(toBigDecimal(module.getMerchantPriceVO().getTotalPrice()));
                BigDecimal explicitShipping = toBigDecimal(module.getMerchantPriceVO().getPostFee());
                if (explicitShipping == null) {
                    explicitShipping = extractExplicitShippingFromBills(rawDetail);
                }
                applyAmountBreakdown(n, n.getAmount(), explicitShipping,
                        explicitShipping == null ? "闲鱼详情未返回可验证运费" : "闲鱼详情明确运费");
                n.setQuantity(parseInt(module.getMerchantPriceVO().getBuyNum()));
            }
        }
        if (rawDetail != null) {
            String tid = rawDetail.path("tid").asText(null);
            if (tid != null && !tid.trim().isEmpty()) {
                n.setOrderId(tid);
            }
            if (n.getGoodsTitle() == null) {
                n.setGoodsTitle(extractTitle(rawDetail));
            }
        }
        extractRentalPeriod(n, rawDetail);
        n.setRawPayload(rawDetail);
        return n;
    }

    /**
     * 增量同步卖家订单到本地快照表（按 order_id 幂等 upsert）。
     *
     * <p>过滤规则：1) 跳过订单状态包含"交易关闭"的订单；2) 只同步商品标题命中
     * 大疆/DJI/Pocket/影石/免押 关键字的订单（云台相机租赁订单），其余标题的订单不入库。
     *
     * <p>增量策略：已存在且内容未变化的订单跳过写库和详情请求，但仍继续翻页；
     * 不能仅凭某一页无变化推断后续页没有未同步订单。
     *
     * @return {upserted, updated, skipped, filtered}
     */
    public Map<String, Object> syncSoldOrders() {
        if (!mtopClient.isCookieConfigured()) {
            Map<String, Object> out = new HashMap<>();
            out.put("upserted", 0);
            out.put("updated", 0);
            out.put("skipped", 0);
            out.put("filtered", 0);
            out.put("unchanged", 0);
            out.put("collisions", 0);
            out.put("detailFailed", 0);
            out.put("degraded", false);
            out.put("success", false);
            out.put("message", "卖家中心 Cookie 未配置，请先通过 POST /api/xianyu/seller/cookie 更新");
            return out;
        }

        String queryCode = properties.getDefaultQueryCode();
        int pages = properties.getMaxPages();
        int cap = properties.getMaxOrders();

        int upserted = 0;
        int updated = 0;
        int skipped = 0;
        int filtered = 0;
        int unchanged = 0;
        int detailFailed = 0;
        int fetched = 0;
        boolean capReached = false;

        pageLoop:
        for (int page = 1; page <= pages; page++) {
            SoldOrderListResponse response = getSoldOrders(page, queryCode, null, null, null);
            SoldOrderListModule module = response.getModule();
            List<SoldOrderItem> items = module != null ? module.getItems() : null;
            if (items == null || items.isEmpty()) {
                break;
            }
            JsonNode rawModule = response.getRaw() != null ? response.getRaw().path("module") : null;
            JsonNode rawItems = rawModule != null && rawModule.isObject()
                    ? rawModule.path("items") : null;

            for (int i = 0; i < items.size(); i++) {
                if (fetched >= cap) {
                    log.info("闲鱼卖家订单同步达到 maxOrders={} 上限，提前停止", cap);
                    capReached = true;
                    break pageLoop;
                }
                SoldOrderItem item = items.get(i);
                if (item == null || item.getCommonData() == null
                        || isBlank(item.getCommonData().getOrderId())) {
                    skipped++;
                    continue;
                }
                fetched++;
                JsonNode rawItem = rawItems != null && rawItems.isArray() && i < rawItems.size()
                        ? rawItems.get(i) : null;
                NormalizedSoldOrder n = normalizeSoldOrder(item, rawItem);

                if (!isRelevantRentalOrder(n)) {
                    filtered++;
                    continue;
                }

                XianyuSellerOrder exist = findOrRestoreSnapshot(n.getOrderId());
                if (exist != null && !hasMeaningfulChange(exist, n)) {
                    // 已同步且核心字段无变化，跳过写库与详情请求（增量同步）
                    unchanged++;
                    continue;
                }

                if (!enrichRentalPeriodFromDetail(null, n, exist)) {
                    detailFailed++;
                }
                XianyuSellerOrder entity = toEntity(n, queryCode, exist, null);
                if (exist == null) {
                    sellerOrderRepository.insert(entity);
                    upserted++;
                } else {
                    entity.setId(exist.getId());
                    sellerOrderRepository.updateById(entity);
                    updated++;
                }
            }

            if (!response.isNextPage()) {
                break;
            }
            if (page >= pages && !capReached) {
                log.info("闲鱼卖家订单同步达到 maxPages={} 上限，提前停止", pages);
            }
        }

        log.info("闲鱼卖家订单同步完成: upserted={}, updated={}, skipped={}, filtered={}",
                upserted, updated, skipped, filtered);
        Map<String, Object> out = new HashMap<>();
        out.put("upserted", upserted);
        out.put("updated", updated);
        out.put("skipped", skipped);
        out.put("filtered", filtered);
        out.put("unchanged", unchanged);
        out.put("detailFailed", detailFailed);
        out.put("collisions", 0);
        out.put("degraded", detailFailed > 0);
        out.put("success", detailFailed == 0);
        return out;
    }

    private JsonNode execute(String api, Map<String, Object> data) {
        try {
            return mtopClient.execute(api, data);
        } catch (IOException e) {
            throw new RuntimeException("闲鱼卖家 Mtop 请求失败（" + api + "）: " + e.getMessage(), e);
        }
    }

    // ==================== 多账号（新增，附加式实现，与上方无账号方法互不影响） ====================

    /** 拉取一页卖家订单（只读，指定账号） */
    public SoldOrderListResponse getSoldOrders(XianyuSellerAccount account, int pageNumber, String queryCode,
                                               Integer rowsPerPage, String orderIds, String orderSearchParam) {
        int page = Math.max(1, pageNumber);
        String qc = (queryCode == null || queryCode.trim().isEmpty())
                ? properties.getDefaultQueryCode() : queryCode.trim();

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("pageNumber", page);
        data.put("rowsPerPage", rowsPerPage != null && rowsPerPage > 0
                ? rowsPerPage : properties.getRowsPerPage());
        data.put("orderIds", orderIds != null ? orderIds : "");
        data.put("queryCode", qc);
        data.put("orderSearchParam", orderSearchParam != null ? orderSearchParam : "{}");

        JsonNode raw = executeForAccount(account, XianyuSellerMtopClient.API_SOLD_LIST, data);
        JsonNode dataNode = raw != null ? raw.get("data") : null;
        SoldOrderListResponse response = dataNode == null || dataNode.isNull()
                ? new SoldOrderListResponse()
                : objectMapper.convertValue(dataNode, SoldOrderListResponse.class);
        response.setRaw(dataNode);
        return response;
    }

    /** 拉取卖家订单详情（只读，指定账号） */
    public SoldOrderDetailResponse getSoldOrderDetail(XianyuSellerAccount account, String tid) {
        if (tid == null || tid.trim().isEmpty()) {
            throw new IllegalArgumentException("tid（闲鱼订单号）不能为空");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("tid", tid.trim());

        JsonNode raw = executeForAccount(account, XianyuSellerMtopClient.API_SOLD_DETAIL, data);
        JsonNode dataNode = raw != null ? raw.get("data") : null;
        SoldOrderDetailResponse response = dataNode == null || dataNode.isNull()
                ? new SoldOrderDetailResponse()
                : objectMapper.convertValue(dataNode, SoldOrderDetailResponse.class);
        response.setRaw(dataNode);
        return response;
    }

    private JsonNode executeForAccount(XianyuSellerAccount account, String api, Map<String, Object> data) {
        if (account == null || account.getId() == null) {
            throw new IllegalArgumentException("闲鱼卖家账号不存在");
        }
        // 实时列表/详情与同步共用冷缓存加载，保证应用刚重启也使用数据库 Cookie。
        mtopClient.ensureAccountSessionLoaded(account.getId(), account.getCookie());
        if (!mtopClient.isCookieConfigured(account.getId())) {
            throw new IllegalArgumentException("账号[" + account.getName() + "] Cookie 未配置");
        }
        try {
            return mtopClient.execute(account.getId(), api, data);
        } catch (IOException e) {
            throw new RuntimeException("闲鱼卖家 Mtop 请求失败（账号=" + account.getName() + ", " + api + "）: "
                    + e.getMessage(), e);
        }
    }

    /**
     * 增量同步指定账号的卖家订单到本地快照表（按 order_id 幂等 upsert，逻辑与无参
     * {@link #syncSoldOrders()} 完全一致，仅改为按账号读取 Cookie / 标记订单归属账号）。
     *
     * @return {upserted, updated, skipped, filtered, message?}
     */
    public Map<String, Object> syncSoldOrders(XianyuSellerAccount account) {
        Map<String, Object> out = new HashMap<>();
        out.put("upserted", 0);
        out.put("updated", 0);
        out.put("skipped", 0);
        out.put("filtered", 0);
        out.put("unchanged", 0);
        out.put("collisions", 0);
        out.put("detailFailed", 0);
        out.put("degraded", false);
        out.put("success", false);

        if (account == null || account.getId() == null) {
            out.put("message", "账号不存在");
            return out;
        }
        if (!Boolean.TRUE.equals(account.getEnabled())) {
            out.put("message", "账号[" + account.getName() + "]已停用，跳过同步");
            return out;
        }
        mtopClient.ensureAccountSessionLoaded(account.getId(), account.getCookie());
        int locallyLinked = xianyuSellerOrderLinkService.reconcileUnlinkedByAccountId(account.getId());
        if (!mtopClient.isCookieConfigured(account.getId())) {
            out.put("linked", locallyLinked);
            out.put("message", "账号[" + account.getName() + "] Cookie 未配置；已复核本地快照关联=" + locallyLinked);
            return out;
        }

        String queryCode = properties.getDefaultQueryCode();
        int pages = properties.getMaxPages();
        int cap = properties.getMaxOrders();

        int upserted = 0;
        int updated = 0;
        int skipped = 0;
        int filtered = 0;
        int unchanged = 0;
        int collisions = 0;
        int detailFailed = 0;
        int fetched = 0;
        boolean capReached = false;

        pageLoop:
        for (int page = 1; page <= pages; page++) {
            SoldOrderListResponse response = getSoldOrders(account, page, queryCode, null, null, null);
            SoldOrderListModule module = response.getModule();
            List<SoldOrderItem> items = module != null ? module.getItems() : null;
            if (items == null || items.isEmpty()) {
                break;
            }
            JsonNode rawModule = response.getRaw() != null ? response.getRaw().path("module") : null;
            JsonNode rawItems = rawModule != null && rawModule.isObject()
                    ? rawModule.path("items") : null;

            for (int i = 0; i < items.size(); i++) {
                if (fetched >= cap) {
                    log.info("闲鱼卖家订单同步（账号={}）达到 maxOrders={} 上限，提前停止", account.getName(), cap);
                    capReached = true;
                    break pageLoop;
                }
                SoldOrderItem item = items.get(i);
                if (item == null || item.getCommonData() == null
                        || isBlank(item.getCommonData().getOrderId())) {
                    skipped++;
                    continue;
                }
                fetched++;
                JsonNode rawItem = rawItems != null && rawItems.isArray() && i < rawItems.size()
                        ? rawItems.get(i) : null;
                NormalizedSoldOrder n = normalizeSoldOrder(item, rawItem);

                JsonNode cardEvidence=rawItem;
                if(cardSync!=null && cardSync.needsDetail(account,n)){
                    try {
                        SoldOrderDetailResponse detail=getSoldOrderDetail(account,n.getOrderId());
                        cardEvidence=detail.getRaw();
                        NormalizedSoldOrder verified=normalizeSoldOrderDetail(detail,cardEvidence);
                        if(verified.getOrderId()!=null && !verified.getOrderId().equals(n.getOrderId()))
                            throw new IllegalArgumentException("存储卡订单详情归属不一致");
                        SoldOrderDetailPriceVO price=detail.getModule()==null?null:detail.getModule().getMerchantPriceVO();
                        if(price!=null){
                            if(item.getPriceVO()==null)item.setPriceVO(new SoldOrderPriceInfo());
                            if(!isBlank(price.getTotalPrice()))item.getPriceVO().setTotalPrice(price.getTotalPrice());
                            if(!isBlank(price.getBuyNum()))item.getPriceVO().setBuyNum(price.getBuyNum());
                        }
                        if(verified.getPaidAt()!=null)n.setPaidAt(verified.getPaidAt());
                        if(verified.getShippingFee()!=null)n.setShippingFee(verified.getShippingFee());
                    }
                    catch(RuntimeException ex){cardEvidence=rawItem;log.warn("存储卡订单详情未验证，本轮只使用列表凭据");}
                }
                if (cardSync != null && cardSync.route(account, n, item, cardEvidence)) {
                    continue;
                }
                if (!isRelevantRentalOrder(n)) {
                    filtered++;
                    continue;
                }

                XianyuSellerOrder exist = findOrRestoreSnapshot(n.getOrderId());
                if (exist != null && exist.getAccountId() != null
                        && !exist.getAccountId().equals(account.getId())) {
                    collisions++;
                    log.error("闲鱼订单归属冲突（orderId={}, ownerAccountId={}, syncingAccountId={}），已拒绝覆盖",
                            n.getOrderId(), exist.getAccountId(), account.getId());
                    continue;
                }
                if (exist != null && !hasMeaningfulChange(exist, n)
                        && !requiresAccountRefresh(exist, account)) {
                    locallyLinked += xianyuSellerOrderLinkService.reconcileByOrderNo(n.getOrderId());
                    unchanged++;
                    continue;
                }

                if (!enrichRentalPeriodFromDetail(account, n, exist)) {
                    detailFailed++;
                }
                XianyuSellerOrder entity = toEntity(n, queryCode, exist, account);
                if (exist == null) {
                    sellerOrderRepository.insert(entity);
                    upserted++;
                } else {
                    entity.setId(exist.getId());
                    sellerOrderRepository.updateById(entity);
                    updated++;
                }
                locallyLinked += xianyuSellerOrderLinkService.reconcileByOrderNo(n.getOrderId());
            }

            if (!response.isNextPage()) {
                break;
            }
            if (page >= pages && !capReached) {
                log.info("闲鱼卖家订单同步（账号={}）达到 maxPages={} 上限，提前停止", account.getName(), pages);
            }
        }

        log.info("闲鱼卖家订单同步完成（账号={}）: upserted={}, updated={}, skipped={}, filtered={}",
                account.getName(), upserted, updated, skipped, filtered);
        out.put("upserted", upserted);
        out.put("updated", updated);
        out.put("skipped", skipped);
        out.put("filtered", filtered);
        out.put("unchanged", unchanged);
        out.put("collisions", collisions);
        out.put("detailFailed", detailFailed);
        out.put("linked", locallyLinked);
        boolean degraded = detailFailed > 0;
        boolean success = collisions == 0 && !degraded;
        out.put("degraded", degraded);
        out.put("success", success);
        if (collisions > 0) {
            out.put("message", "检测到 " + collisions + " 个订单归属冲突；当前账号可能配置了其他账号的 Cookie");
        } else if (degraded) {
            out.put("message", "有 " + detailFailed + " 个订单详情拉取失败，本次同步已标记为降级");
        }
        return out;
    }

    /**
     * 同步当前账号下的一笔指定卖家订单到本地快照。
     *
     * <p>该方法只写 {@code xianyu_seller_order}，不会创建租赁订单。订单号始终按
     * 字符串精确比较，避免 19 位订单号被数值化后丢失精度。</p>
     */
    public Map<String, Object> syncSoldOrder(XianyuSellerAccount account, String orderId) {
        if (account == null || account.getId() == null) {
            throw new IllegalArgumentException("闲鱼卖家账号不存在");
        }
        if (!Boolean.TRUE.equals(account.getEnabled())) {
            throw new IllegalArgumentException("闲鱼卖家账号未启用");
        }
        String targetOrderId = orderId == null ? "" : orderId.trim();
        if (targetOrderId.isEmpty()) {
            throw new IllegalArgumentException("闲鱼订单号不能为空");
        }

        SoldOrderListResponse response = getSoldOrders(account, 1, "ALL", 1, targetOrderId, null);
        SoldOrderListModule module = response != null ? response.getModule() : null;
        List<SoldOrderItem> items = module != null ? module.getItems() : null;
        JsonNode rawItems = response != null && response.getRaw() != null
                ? response.getRaw().path("module").path("items") : null;

        SoldOrderItem matchedItem = null;
        JsonNode matchedRaw = null;
        if (items != null) {
            for (int i = 0; i < items.size(); i++) {
                SoldOrderItem candidate = items.get(i);
                String candidateOrderId = candidate != null && candidate.getCommonData() != null
                        ? candidate.getCommonData().getOrderId() : null;
                if (targetOrderId.equals(candidateOrderId)) {
                    matchedItem = candidate;
                    if (rawItems != null && rawItems.isArray() && i < rawItems.size()) {
                        matchedRaw = rawItems.get(i);
                    }
                    break;
                }
            }
        }
        if (matchedItem == null) {
            throw new IllegalArgumentException("闲鱼未返回指定订单，或该订单不属于当前卖家账号");
        }

        NormalizedSoldOrder normalized = normalizeSoldOrder(matchedItem, matchedRaw);
        if (!isRelevantRentalOrder(normalized)) {
            throw new IllegalArgumentException("该订单不符合卖家订单同步条件");
        }
        // 任何上游筛选异常都不得把另一笔订单写入本地快照。
        if (!targetOrderId.equals(normalized.getOrderId())) {
            throw new IllegalArgumentException("闲鱼返回订单号与请求订单号不一致");
        }

        XianyuSellerOrder exist = findOrRestoreSnapshot(targetOrderId);
        if (exist != null && exist.getAccountId() != null && !exist.getAccountId().equals(account.getId())) {
            log.error("闲鱼订单归属冲突（orderId={}, ownerAccountId={}, syncingAccountId={}），已拒绝覆盖",
                    targetOrderId, exist.getAccountId(), account.getId());
            throw new IllegalStateException("订单已归属其他闲鱼卖家账号，已拒绝覆盖");
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("orderId", targetOrderId);
        if (exist != null && !hasMeaningfulChange(exist, normalized)
                && !requiresAccountRefresh(exist, account)) {
            int linked = xianyuSellerOrderLinkService.reconcileByOrderNo(targetOrderId);
            out.put("outcome", "UNCHANGED");
            out.put("snapshotId", exist.getId());
            out.put("linked", linked > 0 || exist.getRentalOrderId() != null);
            out.put("linkedCount", linked);
            out.put("degraded", false);
            out.put("success", true);
            appendAmountBreakdown(out, exist);
            return out;
        }

        boolean detailLoaded = enrichRentalPeriodFromDetail(account, normalized, exist);
        XianyuSellerOrder entity = toEntity(normalized, "ALL", exist, account);
        if (exist == null) {
            sellerOrderRepository.insert(entity);
            out.put("outcome", "CREATED");
        } else {
            entity.setId(exist.getId());
            sellerOrderRepository.updateById(entity);
            out.put("outcome", "UPDATED");
        }
        int linked = xianyuSellerOrderLinkService.reconcileByOrderNo(targetOrderId);
        out.put("snapshotId", entity.getId());
        out.put("linked", linked > 0 || entity.getRentalOrderId() != null);
        out.put("linkedCount", linked);
        out.put("degraded", !detailLoaded);
        out.put("success", detailLoaded);
        appendAmountBreakdown(out, entity);
        if (!detailLoaded) {
            out.put("message", "订单基础信息已同步，租期详情读取失败，可稍后再次同步补齐");
        }
        return out;
    }

    /**
     * 订单快照的外部订单号在表上全局唯一。若运营曾逻辑删除快照，后续上游再次
     * 返回该订单时恢复同一行并清除过期租赁关联，而不是插入失败或创建第二条快照。
     */
    private XianyuSellerOrder findOrRestoreSnapshot(String orderId) {
        XianyuSellerOrder existing = sellerOrderRepository.findAnyByOrderId(orderId);
        if (existing != null && Boolean.TRUE.equals(existing.getDeleteStatus())) {
            if (sellerOrderRepository.restoreDeletedById(existing.getId()) != 1) {
                throw new IllegalStateException("卖家订单快照恢复失败，请重试");
            }
            existing.setDeleteStatus(false);
            existing.setRentalOrderId(null);
            // 已删除快照不再占有原账号，下一次账号同步会将归属写回当前账号。
            existing.setAccountId(null);
            existing.setAccountName(null);
        }
        return existing;
    }

    private boolean requiresAccountRefresh(XianyuSellerOrder existing, XianyuSellerAccount account) {
        return account != null && !java.util.Objects.equals(existing.getAccountId(), account.getId());
    }

    private boolean enrichRentalPeriodFromDetail(XianyuSellerAccount account, NormalizedSoldOrder target, XianyuSellerOrder existing) {
        try {
            SoldOrderDetailResponse detail = account != null
                    ? getSoldOrderDetail(account, target.getOrderId())
                    : getSoldOrderDetail(target.getOrderId());
            NormalizedSoldOrder normalizedDetail = normalizeSoldOrderDetail(detail, detail.getRaw());
            boolean periodOk = mergeRentalPeriod(account, target, normalizedDetail, existing);
            if (normalizedDetail.getAmount() != null) {
                target.setAmount(normalizedDetail.getAmount());
            }
            // 详情的明确运费优先于列表；详情缺失时保留列表的已验证拆分。
            if (normalizedDetail.getAmountBreakdownStatus() != null
                    && ("VERIFIED".equals(normalizedDetail.getAmountBreakdownStatus())
                    || !"VERIFIED".equals(target.getAmountBreakdownStatus()))) {
                target.setRentalAmount(normalizedDetail.getRentalAmount());
                target.setShippingFee(normalizedDetail.getShippingFee());
                target.setAmountBreakdownStatus(normalizedDetail.getAmountBreakdownStatus());
                target.setAmountBreakdownMessage(normalizedDetail.getAmountBreakdownMessage());
            }
            target.setRawPayload(normalizedDetail.getRawPayload());
            return periodOk;
        } catch (RuntimeException ex) {
            // 单笔详情异常不能阻断全量订单快照；列表中的订单基础信息仍会正常同步。
            log.warn("租期详情拉取失败，保留订单基础快照（orderId={}）: {}",
                    target.getOrderId(), ex.getMessage());
            return false;
        }
    }

    private boolean mergeRentalPeriod(XianyuSellerAccount account, NormalizedSoldOrder target,
                                      NormalizedSoldOrder detail, XianyuSellerOrder existing) {
        // This repair fills gaps only; never replace a valid persisted period with a newer response.
        if (existing != null && existing.getRentalStartDate() != null && existing.getRentalEndDate() != null
                && !existing.getRentalEndDate().isBefore(existing.getRentalStartDate())) {
            target.setRentalStartDate(existing.getRentalStartDate());
            target.setRentalEndDate(existing.getRentalEndDate());
            target.setRentalDays(existing.getRentalDays() != null ? existing.getRentalDays()
                    : new XianyuRentalTimelineParser.Period(existing.getRentalStartDate(), existing.getRentalEndDate()).days);
            target.setRentalPeriodText(existing.getRentalPeriodText() != null ? existing.getRentalPeriodText()
                    : new XianyuRentalTimelineParser.Period(existing.getRentalStartDate(), existing.getRentalEndDate()).text());
            return true;
        }
        XianyuRentalTimelineParser.Period period = null;
        String source = "bill";
        try {
            if (detail.getRentalStartDate() != null && detail.getRentalEndDate() != null) {
                period = new XianyuRentalTimelineParser.Period(detail.getRentalStartDate(), detail.getRentalEndDate());
            } else if (account != null && account.getId() != null) {
                if (existing != null && existing.getAccountId() != null && !account.getId().equals(existing.getAccountId()))
                    throw new IllegalArgumentException("account_identity_mismatch");
                String merchantOrder = detail.getRawPayload().path("module").path("merchantCommonData").path("orderId").asText("");
                if (!target.getOrderId().equals(merchantOrder)) throw new IllegalArgumentException("merchant_order_identity_mismatch");
                Map<String, Object> identity = mtopClient.verifyAccountSession(account.getId());
                Object name = identity == null ? null : identity.get("displayName");
                if (!(name instanceof String) || ((String) name).trim().isEmpty())
                    name = identity == null ? null : identity.get("displayNick");
                if (isBlank(account.getName()) || !account.getName().equals(name))
                    throw new IllegalArgumentException("seller_identity_mismatch");
                Map<String, Object> request = new LinkedHashMap<>();
                request.put("tid", target.getOrderId());
                JsonNode web = mtopClient.execute(account.getId(), "mtop.idle.web.trade.order.detail", request);
                period = XianyuRentalTimelineParser.parse(web == null ? null : web.get("data"), target.getOrderId());
                source = "leasing_timeline";
            }
            if (period == null) {
                periodLog(account, target, "missing", "no_rental_period");
                return true; // Missing upstream evidence is not a transport failure; leave fields empty.
            }
            if (existing != null && ((existing.getRentalStartDate() != null && !period.start.equals(existing.getRentalStartDate()))
                    || (existing.getRentalEndDate() != null && !period.end.equals(existing.getRentalEndDate()))))
                throw new IllegalArgumentException("existing_period_conflict");
            target.setRentalStartDate(period.start); target.setRentalEndDate(period.end); target.setRentalDays(period.days);
            target.setRentalPeriodText("bill".equals(source) ? detail.getRentalPeriodText() : period.text());
            periodLog(account, target, "filled", source);
            return true;
        } catch (IllegalArgumentException e) {
            periodLog(account, target, "rejected", e.getMessage() != null && e.getMessage().matches("[a-z_]+")
                    ? e.getMessage() : "invalid_rental_evidence");
        } catch (Exception e) {
            periodLog(account, target, "fetch_failed", e.getClass().getSimpleName());
        }
        return false;
    }

    private void periodLog(XianyuSellerAccount account, NormalizedSoldOrder order, String outcome, String reason) {
        String number = order.getOrderId() == null ? "" : order.getOrderId();
        String tail = number.substring(Math.max(0, number.length() - 6));
        log.info("seller_rental_period accountId={} orderTail={} outcome={} reason={}",
                account == null ? null : account.getId(), tail, outcome, reason);
    }

    private XianyuSellerOrder toEntity(NormalizedSoldOrder n, String queryCode, XianyuSellerOrder exist,
                                        XianyuSellerAccount account) {
        XianyuSellerOrder e = new XianyuSellerOrder();
        e.setOrderId(n.getOrderId());
        if (account != null) {
            e.setAccountId(account.getId());
            e.setAccountName(account.getName());
        } else if (exist != null) {
            e.setAccountId(exist.getAccountId());
            e.setAccountName(exist.getAccountName());
        }
        e.setItemId(n.getItemId());
        e.setOrderStatus(n.getOrderStatus());
        e.setQueryCode(queryCode);
        e.setTitle(n.getGoodsTitle());
        e.setBuyerId(n.getBuyerId());
        e.setBuyerNick(n.getBuyerNick());
        e.setQuantity(n.getQuantity());
        // amount 继续保存客户实付总额，兼容现有列表/API；ERP 建单只能使用 rentalAmount。
        e.setAmount(n.getAmount());
        e.setRentalAmount(n.getRentalAmount());
        e.setShippingFee(n.getShippingFee());
        e.setAmountBreakdownStatus(n.getAmountBreakdownStatus());
        e.setAmountBreakdownMessage(n.getAmountBreakdownMessage());
        e.setOrderCreateTime(n.getCreatedAt());
        e.setOrderPaidTime(n.getPaidAt());
        e.setOrderConsignTime(n.getConsignAt());
        e.setOrderFinishTime(n.getCompletedAt());
        e.setRentalStartDate(n.getRentalStartDate() != null ? n.getRentalStartDate()
                : exist != null ? exist.getRentalStartDate() : null);
        e.setRentalEndDate(n.getRentalEndDate() != null ? n.getRentalEndDate()
                : exist != null ? exist.getRentalEndDate() : null);
        e.setRentalDays(n.getRentalDays() != null ? n.getRentalDays()
                : exist != null ? exist.getRentalDays() : null);
        e.setRentalPeriodText(n.getRentalPeriodText() != null ? n.getRentalPeriodText()
                : exist != null ? exist.getRentalPeriodText() : null);
        e.setReceiverName(n.getReceiverName() != null ? n.getReceiverName()
                : exist != null ? exist.getReceiverName() : null);
        e.setReceiverMobile(n.getReceiverMobile() != null ? n.getReceiverMobile()
                : exist != null ? exist.getReceiverMobile() : null);
        e.setReceiverAddress(n.getReceiverAddress() != null ? n.getReceiverAddress()
                : exist != null ? exist.getReceiverAddress() : null);
        e.setReceiverInfoMasked(n.getReceiverInfoMasked() != null ? n.getReceiverInfoMasked()
                : exist != null ? exist.getReceiverInfoMasked() : null);
        e.setCoverImageUrl(n.getGoodsImageUrl() != null ? n.getGoodsImageUrl()
                : exist != null ? exist.getCoverImageUrl() : null);
        e.setRawPayload(n.getRawPayload() != null ? n.getRawPayload().toString() : null);
        e.setLastSyncTime(LocalDateTime.now());
        try {
            RentalOrder rental = rentalOrderRepository.findByOrderNo(n.getOrderId());
            if (rental != null) {
                e.setRentalOrderId(rental.getId());
            }
        } catch (Exception ex) {
            log.warn("匹配租赁订单失败（orderId={}）: {}", n.getOrderId(), ex.getMessage());
        }
        return e;
    }

    /** 从闲鱼详情账单文案提取租期，例如：租期4天 · 08月03日至08月06日。 */
    private static void extractRentalPeriod(NormalizedSoldOrder target, JsonNode rawDetail) {
        JsonNode bills = rawDetail == null ? null
                : rawDetail.path("module").path("orderInfoVO").path("priceInfo").path("billList");
        if (bills == null || !bills.isArray()) {
            return;
        }
        int year = rentalPeriodYear(rawDetail);
        for (JsonNode bill : bills) {
            String title = bill.path("title").asText("");
            Matcher matcher = RENTAL_PERIOD_PATTERN.matcher(title);
            if (!matcher.find()) {
                continue;
            }
            try {
                LocalDate start = LocalDate.of(year, Integer.parseInt(matcher.group(2)),
                        Integer.parseInt(matcher.group(3)));
                LocalDate end = LocalDate.of(year, Integer.parseInt(matcher.group(4)),
                        Integer.parseInt(matcher.group(5)));
                if (end.isBefore(start)) {
                    end = end.plusYears(1);
                }
                target.setRentalDays(Integer.parseInt(matcher.group(1)));
                target.setRentalStartDate(start);
                target.setRentalEndDate(end);
                target.setRentalPeriodText(title);
                return;
            } catch (RuntimeException ignored) {
                // 遇到不合法日期时继续扫描其它账单，不把猜测日期写入订单。
            }
        }
    }

    private static int rentalPeriodYear(JsonNode rawDetail) {
        String createTime = rawDetail.path("module").path("merchantCommonData")
                .path("createTime").asText("");
        Matcher matcher = Pattern.compile("^(\\d{4})-").matcher(createTime);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : LocalDate.now().getYear();
    }

    /** 订单状态是否为关闭或取消类终态（实时列表和同步均应跳过）。 */
    private static boolean isExcludedStatus(String orderStatus) {
        if (isBlank(orderStatus)) {
            return false;
        }
        for (String keyword : EXCLUDED_STATUS_KEYWORDS) {
            if (orderStatus.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    /** 商品标题是否命中云台相机租赁关键字（大疆/DJI/Pocket/影石/免押） */
    private static boolean matchesRentalKeyword(String title) {
        if (isBlank(title)) {
            return false;
        }
        String upper = title.toUpperCase(Locale.ROOT);
        for (String keyword : TITLE_KEYWORDS) {
            if (upper.contains(keyword.toUpperCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /** 实时查看和同步入库唯一的订单准入判断。 */
    private static boolean isRelevantRentalOrder(NormalizedSoldOrder order) {
        return order != null
                && !isExcludedStatus(order.getOrderStatus())
                && matchesRentalKeyword(order.getGoodsTitle());
    }

    /** 判断新拉取的订单相对本地快照是否有需要落库的实质变化（增量同步判据） */
    private static boolean hasMeaningfulChange(XianyuSellerOrder exist, NormalizedSoldOrder n) {
        // 列表字段未变化但详情曾失败时，必须继续尝试补齐权威租期。
        if (exist.getRentalStartDate() == null || exist.getRentalEndDate() == null
                || exist.getRentalDays() == null || isBlank(exist.getRentalPeriodText())) {
            return true;
        }
        if (!Objects.equals(exist.getOrderStatus(), n.getOrderStatus())) {
            return true;
        }
        if (!Objects.equals(exist.getOrderPaidTime(), n.getPaidAt())) {
            return true;
        }
        if (!Objects.equals(exist.getOrderConsignTime(), n.getConsignAt())) {
            return true;
        }
        if (!Objects.equals(exist.getOrderFinishTime(), n.getCompletedAt())) {
            return true;
        }
        if (!Objects.equals(exist.getQuantity(), n.getQuantity())) {
            return true;
        }
        if (!Objects.equals(exist.getReceiverName(), n.getReceiverName())) {
            return true;
        }
        if (!Objects.equals(exist.getReceiverMobile(), n.getReceiverMobile())) {
            return true;
        }
        if (!Objects.equals(exist.getReceiverAddress(), n.getReceiverAddress())) {
            return true;
        }
        if (isBlank(exist.getCoverImageUrl()) && !isBlank(n.getGoodsImageUrl())) {
            // 老数据补拍封面图（新增字段上线前同步的订单本地没有图，闲鱼那边一直有）
            return true;
        }
        if (!sameAmount(exist.getAmount(), n.getAmount())
                || !sameAmount(exist.getRentalAmount(), n.getRentalAmount())
                || !sameAmount(exist.getShippingFee(), n.getShippingFee())
                || !Objects.equals(exist.getAmountBreakdownStatus(), n.getAmountBreakdownStatus())
                || !Objects.equals(exist.getAmountBreakdownMessage(), n.getAmountBreakdownMessage())) {
            return true;
        }
        return false;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static void appendAmountBreakdown(Map<String, Object> out, XianyuSellerOrder order) {
        if (order == null) return;
        out.put("paidAmount", order.getAmount());
        out.put("rentalAmount", order.getRentalAmount());
        out.put("shippingFee", order.getShippingFee());
        out.put("amountBreakdownStatus", order.getAmountBreakdownStatus());
        out.put("amountBreakdownMessage", order.getAmountBreakdownMessage());
    }

    private static boolean sameAmount(BigDecimal left, BigDecimal right) {
        return left == null ? right == null : right != null && left.compareTo(right) == 0;
    }

    /**
     * 金额拆分只信任上游明确运费字段。未提供、格式非法或与实付不一致时不回退为“全额租金”。
     */
    private static void applyAmountBreakdown(NormalizedSoldOrder target, BigDecimal paidAmount,
                                             BigDecimal shippingFee, String source) {
        if (paidAmount == null) {
            markAmountUnresolved(target, "闲鱼未返回实付总额");
            return;
        }
        if (shippingFee == null) {
            markAmountUnresolved(target, source);
            return;
        }
        if (shippingFee.compareTo(BigDecimal.ZERO) < 0 || shippingFee.compareTo(paidAmount) > 0) {
            markAmountUnresolved(target, "闲鱼运费与实付总额不一致");
            return;
        }
        target.setShippingFee(shippingFee.setScale(2, RoundingMode.HALF_UP));
        target.setRentalAmount(paidAmount.subtract(shippingFee).setScale(2, RoundingMode.HALF_UP));
        target.setAmountBreakdownStatus("VERIFIED");
        target.setAmountBreakdownMessage(source);
    }

    private static void markAmountUnresolved(NormalizedSoldOrder target, String message) {
        target.setRentalAmount(null);
        target.setShippingFee(null);
        target.setAmountBreakdownStatus("UNRESOLVED");
        target.setAmountBreakdownMessage(message);
    }

    /** 从详情账单中读取明确的运费条目，金额字段必须存在且只允许一个运费条目。 */
    private static BigDecimal extractExplicitShippingFromBills(JsonNode rawDetail) {
        JsonNode bills = rawDetail == null ? null
                : rawDetail.path("module").path("orderInfoVO").path("priceInfo").path("billList");
        if (bills == null || !bills.isArray()) return null;
        BigDecimal shipping = null;
        for (JsonNode bill : bills) {
            String title = bill.path("title").asText("").trim();
            if (!SHIPPING_BILL_TITLE_PATTERN.matcher(title).matches()) continue;
            BigDecimal value = firstAmount(
                    bill.path("amount").asText(null), bill.path("price").asText(null),
                    bill.path("value").asText(null), bill.path("fee").asText(null));
            if (value == null || shipping != null) return null;
            shipping = value;
        }
        return shipping;
    }

    private static BigDecimal firstAmount(String... candidates) {
        for (String candidate : candidates) {
            BigDecimal value = toBigDecimal(candidate);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private static BigDecimal toBigDecimal(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        try {
            return new BigDecimal(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Integer parseInt(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String extractTitle(JsonNode raw) {
        if (raw == null) {
            return null;
        }
        // 真实列表项：itemVO.title；兼容其他来源路径
        String title = raw.path("itemVO").path("title").asText(null);
        if (title == null || title.trim().isEmpty()) {
            title = raw.path("content").path("detailInfo").path("auctionTitle").asText(null);
        }
        if (title == null || title.trim().isEmpty()) {
            title = raw.path("title").asText(null);
        }
        return (title == null || title.trim().isEmpty()) ? null : title;
    }

    private static Integer extractQuantity(JsonNode raw) {
        if (raw == null) {
            return null;
        }
        for (String field : new String[]{"buyNum", "quantity", "buyAmount"}) {
            JsonNode node = raw.path(field);
            if (!node.isMissingNode() && !node.isNull()) {
                Integer value = parseInt(node.asText(null));
                if (value != null) {
                    return value;
                }
            }
        }
        return null;
    }

    /**
     * 类型化订单项 + 原始 JsonNode。
     */
    @Data
    public static class SoldOrderEntry {
        private final SoldOrderItem item;
        private final JsonNode raw;

        public SoldOrderEntry(SoldOrderItem item, JsonNode raw) {
            this.item = item;
            this.raw = raw;
        }
    }
}
