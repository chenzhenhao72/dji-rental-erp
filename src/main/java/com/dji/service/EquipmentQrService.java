package com.dji.service;

import cn.hutool.core.util.IdUtil;
import cn.hutool.extra.qrcode.QrCodeUtil;
import cn.hutool.extra.qrcode.QrConfig;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.dji.common.OrderStatusRules;
import com.dji.common.util.RedisUtil;
import com.dji.entity.Category;
import com.dji.entity.Equipment;
import com.dji.entity.NiuniuOrderSnapshot;
import com.dji.entity.RentalOrder;
import com.dji.repository.CategoryRepository;
import com.dji.repository.EquipmentRepository;
import com.dji.repository.NiuniuOrderSnapshotRepository;
import com.dji.repository.RentalOrderRepository;
import com.dji.security.DataScope;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 设备二维码标签：token 发放、二维码图片生成，以及扫码后的信息组装。
 * <p>标签上只印 token，不印自增 ID；token 随机且带唯一索引，避免被顺序枚举出全部设备。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EquipmentQrService {

    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    /** 客户可凭凭证查询的订单状态：发货之后（含已完结），见 findOrderByCredential */
    private static final List<String> QUERYABLE_STATUSES = java.util.Arrays.asList(
            OrderStatusRules.SHIPPED,
            OrderStatusRules.DELIVERED,
            OrderStatusRules.RETURNING,
            OrderStatusRules.COMPLETED);

    /** 租期结束多少天内仍可查询 */
    private static final int QUERYABLE_DAYS = 90;
    /** token 生成冲突极小概率，留少量重试即可 */
    private static final int TOKEN_RETRY = 5;
    private static final String GUESS_KEY_PREFIX = "EQ_SCAN_GUESS:";
    private static final int GUESS_MAX_ATTEMPTS = 10;
    private static final long GUESS_WINDOW_SECONDS = 600;

    private final EquipmentRepository equipmentRepository;
    private final CategoryRepository categoryRepository;
    private final RentalOrderRepository rentalOrderRepository;
    private final NiuniuOrderSnapshotRepository niuniuOrderSnapshotRepository;
    private final OrderAccessoryService orderAccessoryService;
    private final RedisUtil redisUtil;
    private final ObjectMapper objectMapper;

    /** 扫码落地页地址前缀，默认取全局 app.base-url，换域名只需改那一处 */
    @Value("${equipment.qr.base-url:${app.base-url}}")
    private String qrBaseUrl;

    /** 二维码承载的完整链接 */
    public String buildScanUrl(String token) {
        String base = qrBaseUrl == null ? "" : qrBaseUrl.trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base + "/eq/" + token;
    }

    /**
     * 取设备的 token，没有就补发一个。
     * <p>唯一索引兜底：并发下重复插入会抛 DuplicateKeyException，重试即可。</p>
     */
    @Transactional
    public String ensureToken(Long equipmentId) {
        Equipment equipment = equipmentRepository.findById(equipmentId);
        if (equipment == null) {
            throw new IllegalArgumentException("设备不存在");
        }
        if (StringUtils.hasText(equipment.getQrToken())) {
            return equipment.getQrToken();
        }
        for (int attempt = 0; attempt < TOKEN_RETRY; attempt++) {
            String token = IdUtil.fastSimpleUUID();
            try {
                int updated = equipmentRepository.update(null, new UpdateWrapper<Equipment>()
                        .eq("id", equipmentId)
                        .isNull("qr_token")
                        .set("qr_token", token));
                if (updated == 1) {
                    return token;
                }
                // 已被并发请求补发，直接读回来用
                Equipment fresh = equipmentRepository.findById(equipmentId);
                if (fresh != null && StringUtils.hasText(fresh.getQrToken())) {
                    return fresh.getQrToken();
                }
            } catch (DuplicateKeyException ignored) {
                // token 撞车，换一个再试
            }
        }
        throw new IllegalStateException("设备二维码标识生成失败，请重试");
    }

    /** 生成二维码 PNG 字节；带白边，便于打印后扫描 */
    public byte[] renderQrPng(String token, int size) {
        int side = Math.min(Math.max(size, 120), 1024);
        QrConfig config = new QrConfig(side, side);
        config.setMargin(2);
        return QrCodeUtil.generatePng(buildScanUrl(token), config);
    }

    /**
     * 员工扫码视图：设备档案 + 当前在途订单 + 当前状态下允许做的操作。
     * <p>调用方需已鉴权；这里不做脱敏。</p>
     */
    public Map<String, Object> staffScan(String token) {
        Equipment equipment = requireEquipment(token);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("equipment", equipmentBrief(equipment, true));

        RentalOrder order = findActiveOrder(equipment.getId());
        if (order == null) {
            result.put("order", null);
            result.put("actions", java.util.Collections.emptyList());
            return result;
        }
        // 与订单列表、排机看板同一口径：不在本人可见范围内的订单，只告知设备在租，不给明细也不给操作
        if (!DataScope.canViewOrder(order)) {
            result.put("order", null);
            result.put("actions", java.util.Collections.emptyList());
            result.put("orderRestricted", true);
            return result;
        }

        Map<String, Object> orderMap = new LinkedHashMap<>();
        orderMap.put("id", order.getId());
        orderMap.put("orderNo", order.getOrderNo());
        orderMap.put("status", order.getStatus());
        orderMap.put("customerName", order.getCustomerName());
        orderMap.put("customerMobile", order.getCustomerMobile());
        orderMap.put("startDate", format(order.getStartDate()));
        orderMap.put("endDate", format(order.getEndDate()));
        orderMap.put("rentalDays", order.getRentalDays());
        orderMap.put("totalRentalFee", order.getTotalRentalFee());
        orderMap.put("depositStatus", order.getDepositStatus());
        orderMap.put("niuniuDepositNo", order.getNiuniuDepositNo());
        orderMap.put("logisticsCompanyName", order.getLogisticsCompanyName());
        orderMap.put("trackingNoSend", order.getTrackingNoSend());
        orderMap.put("trackingNoReturn", order.getTrackingNoReturn());
        // 随机配件：扫码出货时照着这份清单装箱，漏装比装错更难追回
        orderMap.put("accessories", orderAccessoryService.findByOrder(order.getId()).stream()
                .map(a -> {
                    Map<String, Object> line = new LinkedHashMap<>();
                    line.put("name", a.getAccessoryName());
                    line.put("qty", a.getQty());
                    return line;
                })
                .collect(java.util.stream.Collectors.toList()));
        orderMap.put("sendEstimateDays", order.getSendEstimateDays());
        orderMap.put("returnEstimateDays", order.getReturnEstimateDays());
        // 已直发的单不能再直发，扫码页据此隐藏按钮
        orderMap.put("directShipToOrderId", order.getDirectShipToOrderId());
        result.put("order", orderMap);
        result.put("actions", allowedActions(order.getStatus()));
        return result;
    }

    /**
     * 只按状态给出可做的动作，真正的权限与状态校验仍在各自的订单接口里，
     * 这里只是让扫码页少显示几个必然失败的按钮。
     */
    private List<String> allowedActions(String status) {
        if (status == null) return java.util.Collections.emptyList();
        switch (status) {
            case OrderStatusRules.PENDING:
                return java.util.Collections.emptyList();
            case OrderStatusRules.CONFIRMED:
                return java.util.Arrays.asList("SEND");
            case OrderStatusRules.SHIPPED:
                return java.util.Arrays.asList("DELIVER");
            case OrderStatusRules.DELIVERED:
                return java.util.Arrays.asList("RETURN");
            case OrderStatusRules.RETURNING:
                return java.util.Arrays.asList("COMPLETE");
            default:
                return java.util.Collections.emptyList();
        }
    }

    /**
     * 客户扫码视图：只给设备与机型层面的公开信息。
     * <p>不含订单号、客户姓名、手机号；是否在租只给布尔值，具体租期要再验手机号后四位。</p>
     */
    public Map<String, Object> publicScan(String token) {
        Equipment equipment = requireEquipment(token);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("equipment", equipmentBrief(equipment, false));

        Category category = equipment.getCategoryId() == null
                ? null : categoryRepository.selectById(equipment.getCategoryId());
        Map<String, Object> guide = new LinkedHashMap<>();
        guide.put("categoryName", category == null ? null : category.getName());
        guide.put("image", category == null ? null : category.getImage());
        guide.put("sections", buildGuideSections(category));
        result.put("guide", guide);

        // 用「有没有可查询的租约」来决定是否显示查询框，而不是「有没有进行中的租约」。
        // 订单完结后客户仍然需要查归还时间和验机记录，口径必须和 findOrderByCredential 一致，
        // 否则会出现「框都不给，但其实查得到」的矛盾
        result.put("hasActiveRental", hasQueryableRental(equipment.getId()));
        return result;
    }

    /** 这台设备上是否存在客户可凭凭证查询的订单，口径见 findOrderByCredential */
    private boolean hasQueryableRental(Long equipmentId) {
        LocalDate earliestEnd = LocalDate.now().minusDays(QUERYABLE_DAYS);
        return rentalOrderRepository.selectList(new LambdaQueryWrapper<RentalOrder>()
                        .eq(RentalOrder::getEquipmentId, equipmentId)
                        .eq(RentalOrder::getDeleteStatus, false)
                        .in(RentalOrder::getStatus, QUERYABLE_STATUSES))
                .stream()
                .anyMatch(o -> o.getEndDate() == null || !o.getEndDate().isBefore(earliestEnd));
    }

    /**
     * 组装客户扫码页要展示的机型说明章节。
     * <p>优先用新的 guide_sections（章节 + 文字/图片/视频块）；该字段为空或解析失败时，
     * 回退到早期的两个纯文本字段，保证老数据仍然能显示。</p>
     */
    private List<Map<String, Object>> buildGuideSections(Category category) {
        if (category == null) {
            return java.util.Collections.emptyList();
        }
        List<Map<String, Object>> parsed = parseGuideSections(category.getGuideSections());
        if (!parsed.isEmpty()) {
            return parsed;
        }
        List<Map<String, Object>> legacy = new java.util.ArrayList<>();
        addLegacySection(legacy, "使用教程", category.getUsageGuide());
        addLegacySection(legacy, "参数建议", category.getParamTips());
        return legacy;
    }

    private void addLegacySection(List<Map<String, Object>> target, String title, String content) {
        if (!StringUtils.hasText(content)) {
            return;
        }
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("type", "text");
        block.put("content", content);
        Map<String, Object> section = new LinkedHashMap<>();
        section.put("title", title);
        section.put("blocks", java.util.Collections.singletonList(block));
        target.add(section);
    }

    /**
     * 逐块白名单解析，只放行 text / image / video 三种类型。
     * <p>这些内容会渲染在免登录页面上，不接受任意结构，避免后台误存的内容影响客户端。</p>
     */
    private List<Map<String, Object>> parseGuideSections(String raw) {
        if (!StringUtils.hasText(raw)) {
            return java.util.Collections.emptyList();
        }
        try {
            JsonNode root = objectMapper.readTree(raw);
            if (!root.isArray()) {
                return java.util.Collections.emptyList();
            }
            List<Map<String, Object>> sections = new java.util.ArrayList<>();
            for (JsonNode sectionNode : root) {
                List<Map<String, Object>> blocks = new java.util.ArrayList<>();
                for (JsonNode blockNode : sectionNode.path("blocks")) {
                    Map<String, Object> block = parseBlock(blockNode);
                    if (block != null) {
                        blocks.add(block);
                    }
                }
                String title = sectionNode.path("title").asText("");
                if (blocks.isEmpty() && !StringUtils.hasText(title)) {
                    continue;
                }
                Map<String, Object> section = new LinkedHashMap<>();
                section.put("title", title);
                section.put("blocks", blocks);
                sections.add(section);
            }
            return sections;
        } catch (Exception e) {
            log.warn("机型说明 JSON 解析失败，已按空处理: {}", e.getMessage());
            return java.util.Collections.emptyList();
        }
    }

    private Map<String, Object> parseBlock(JsonNode node) {
        String type = node.path("type").asText("");
        Map<String, Object> block = new LinkedHashMap<>();
        if ("text".equals(type)) {
            String content = node.path("content").asText("");
            if (!StringUtils.hasText(content)) {
                return null;
            }
            block.put("type", "text");
            block.put("content", content);
            return block;
        }
        if ("image".equals(type) || "video".equals(type)) {
            String url = node.path("url").asText("");
            if (!StringUtils.hasText(url) || !isSafeMediaUrl(url)) {
                return null;
            }
            block.put("type", type);
            block.put("url", url);
            String caption = node.path("caption").asText("");
            if (StringUtils.hasText(caption)) {
                block.put("caption", caption);
            }
            return block;
        }
        return null;
    }

    /** 只允许 http(s) 直链，挡掉 javascript: / data: 这类会被前端当成可点内容的地址 */
    private boolean isSafeMediaUrl(String url) {
        String lower = url.trim().toLowerCase();
        return lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("//");
    }

    /** 凭证字段是 OSS 地址组成的 JSON 数组，解析失败按没有处理，不影响页面其余部分。 */
    private List<String> parseVoucherUrls(String raw) {
        if (!StringUtils.hasText(raw)) {
            return java.util.Collections.emptyList();
        }
        try {
            JsonNode node = objectMapper.readTree(raw);
            if (!node.isArray()) {
                return java.util.Collections.emptyList();
            }
            List<String> urls = new java.util.ArrayList<>();
            for (JsonNode item : node) {
                // 历史数据里既有纯字符串地址，也有 {url, name} 结构
                String url = item.isTextual() ? item.asText() : item.path("url").asText(null);
                if (StringUtils.hasText(url)) {
                    urls.add(url);
                }
            }
            return urls;
        } catch (Exception e) {
            return java.util.Collections.emptyList();
        }
    }

    /** 员工手输/扫码枪输入 SN 时，反查这台设备的二维码标识（没有会自动补发） */
    public String tokenBySn(String sn) {
        if (!StringUtils.hasText(sn)) {
            throw new IllegalArgumentException("请输入设备 SN");
        }
        Equipment equipment = equipmentRepository.findBySn(sn.trim());
        if (equipment == null) {
            throw new IllegalArgumentException("没有找到 SN 为 " + sn.trim() + " 的设备");
        }
        return StringUtils.hasText(equipment.getQrToken())
                ? equipment.getQrToken() : ensureToken(equipment.getId());
    }

    /**
     * 客户验证手机号后四位后，返回自己的归还信息。
     * <p>只回租期与剩余天数，不回订单号、姓名、金额，避免二维码贴在机身被他人扫到后泄露。</p>
     */
    public Map<String, Object> publicRental(String token, String mobileLast4) {
        Equipment equipment = requireEquipment(token);
        // 后四位只有一万种组合，全局 IP 限流挡不住定向爆破，这里再按 token 限制失败次数
        assertNotLockedOut(token);
        // 用凭证反查订单，而不是「先定位当前单再验凭证」。
        // 后者有两个客户会直接撞上的问题：一是订单一完结就查不到了，
        // 可客户在寄回途中、到货后都还需要确认归还时间；二是这台机器一旦排了下一单，
        // 「当前单」就变成新客户那张，上一位客户拿自己的单号来查会被判为凭证错误。
        RentalOrder order = findOrderByCredential(equipment.getId(), mobileLast4);
        if (order == null) {
            // 只对失败计数，正常客户反复查看自己的归还时间不会被误锁。
            // 「查无此单」和「凭证不对」共用同一个错误，避免被拿来探测设备的租赁历史
            recordFailedGuess(token);
            throw new IllegalArgumentException("凭证不正确");
        }

        LocalDate endDate = order.getEndDate();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("startDate", format(order.getStartDate()));
        result.put("endDate", format(endDate));
        result.put("rentalDays", order.getRentalDays());
        result.put("status", order.getStatus());
        if (endDate != null) {
            LocalDate today = LocalDate.now();
            // 负数表示已超期；0 表示今天就是租期最后一天
            result.put("daysLeft", endDate.toEpochDay() - today.toEpochDay());
            result.put("returnDeadline", format(endDate.plusDays(1)));
            result.put("overdue", today.isAfter(endDate));
        }
        result.put("trackingNoReturn", order.getTrackingNoReturn());
        // 凭证照片里常带快递面单，上面有姓名、电话、地址，
        // 所以这块内容始终锁在凭证验证之后，绝不放进免验证的公开区。
        // 优先本单自己的凭证；本单没传就退到这台设备最近一次有凭证的订单，
        // 让客户至少能看到这台机器的实拍状态。
        // 注意：这样可能展示上一位租客那单的凭证，若照片里拍到快递面单会带出对方信息，
        // 因此整块内容始终锁在手机号/快递单号验证之后。
        List<String> media = orderVoucherMedia(order);
        boolean fromThisOrder = !media.isEmpty();
        if (media.isEmpty()) {
            media = latestVoucherMediaOfEquipment(equipment.getId(), order.getId());
        }
        result.put("inspectionMedia", media);
        result.put("mediaFromCurrentOrder", fromThisOrder);
        // 明确区分「没传凭证」和「验证没过」，否则前端两种情况都是一片空白，排查时很难判断
        result.put("hasInspectionMedia", !media.isEmpty());
        return result;
    }

    /**
     * 校验订单本身携带的身份凭证。
     * <p>接受两类：后 4 位（下单手机号、身份证），以及单号全串（寄件/退货快递单号、订单号、免押号）。
     * 单号只有真正下过这一单的人才知道，强度够用，也省得客户记不清下单用的哪个号。</p>
     * <p>牛牛免押那边的手机号/身份证由 {@link #niuniuCredentialMatches} 兜底，见 findOrderByCredential。</p>
     */
    private boolean credentialMatches(RentalOrder order, String input) {
        String value = input == null ? "" : input.trim();
        if (value.isEmpty()) return false;

        if (tailMatches(order.getCustomerMobile(), value)) {
            return true;
        }
        // 身份证后 4 位只能用我们自己录的这份：牛牛回传的身份证恰好把后 4 位打成星号
        // （形如 示例****），那边拿不到，见 niuniuCredentialMatches
        if (tailMatches(order.getCustomerIdCard(), value)) {
            return true;
        }
        // 单号类凭证一律全串比对。它们够长够唯一，强度和快递单号一个量级，
        // 不像后 4 位那样存在碰撞风险，所以可以放心开放。
        return sameCode(order.getTrackingNoSend(), value)
                || sameCode(order.getTrackingNoReturn(), value)
                || sameCode(order.getOrderNo(), value)
                || sameCode(order.getNiuniuDepositNo(), value);
    }

    /** 单号全串比对，忽略空格和大小写（客户常从别处复制过来，容易带空格） */
    private boolean sameCode(String stored, String input) {
        if (!StringUtils.hasText(stored)) return false;
        return stored.replaceAll("\\s", "").equalsIgnoreCase(input.replaceAll("\\s", ""));
    }

    /**
     * 本单没传凭证时的兜底：取这台设备最近一张有凭证的订单。
     * <p>按创建时间倒序找第一张有素材的，只看最近 20 张，避免老设备翻全表。</p>
     */
    private List<String> latestVoucherMediaOfEquipment(Long equipmentId, Long excludeOrderId) {
        if (equipmentId == null) return java.util.Collections.emptyList();
        List<RentalOrder> orders = rentalOrderRepository.selectList(new LambdaQueryWrapper<RentalOrder>()
                .eq(RentalOrder::getEquipmentId, equipmentId)
                .eq(RentalOrder::getDeleteStatus, false)
                .ne(RentalOrder::getStatus, OrderStatusRules.CANCELLED)
                .orderByDesc(RentalOrder::getCreateTime)
                .last("LIMIT 20"));
        for (RentalOrder candidate : orders) {
            if (excludeOrderId != null && excludeOrderId.equals(candidate.getId())) continue;
            List<String> media = orderVoucherMedia(candidate);
            if (!media.isEmpty()) return media;
        }
        return java.util.Collections.emptyList();
    }

    /** 取某一张订单的凭证素材，优先发货凭证（出库时的机况），没有再退到收货凭证。 */
    private List<String> orderVoucherMedia(RentalOrder order) {
        List<String> media = parseVoucherUrls(order.getSendVoucher());
        if (media.isEmpty()) {
            media = parseVoucherUrls(order.getReceiveVoucher());
        }
        return media;
    }

    /** 输错次数超限。单独一个类型，好让接口把「被限流了」和「号码不对」区分开回给客户。 */
    public static class TooManyAttemptsException extends RuntimeException {
        public TooManyAttemptsException(String message) {
            super(message);
        }
    }

    /**
     * 同一个二维码连续输错次数超限就先拒掉。
     * <p>Redis 不可用时放行，不因缓存故障拦住正常客户；仍有全局 IP 限流兜底。</p>
     */
    private void assertNotLockedOut(String token) {
        String value;
        try {
            value = redisUtil.get(GUESS_KEY_PREFIX + token);
        } catch (Exception e) {
            return;
        }
        if (value == null) {
            return;
        }
        long attempts;
        try {
            attempts = Long.parseLong(value.trim());
        } catch (NumberFormatException ignored) {
            return; // 脏数据不影响正常查询
        }
        if (attempts >= GUESS_MAX_ATTEMPTS) {
            throw new TooManyAttemptsException("尝试次数过多，请 10 分钟后再试");
        }
    }

    private void recordFailedGuess(String token) {
        try {
            redisUtil.increment(GUESS_KEY_PREFIX + token, GUESS_WINDOW_SECONDS);
        } catch (Exception ignored) {
            // 计数失败不影响主流程
        }
    }

    private Equipment requireEquipment(String token) {
        if (!StringUtils.hasText(token)) {
            throw new IllegalArgumentException("二维码无效");
        }
        Equipment equipment = equipmentRepository.findByQrToken(token.trim());
        if (equipment == null) {
            throw new IllegalArgumentException("二维码无效或设备已删除");
        }
        return equipment;
    }

    private Map<String, Object> equipmentBrief(Equipment equipment, boolean internal) {
        Category category = equipment.getCategoryId() == null
                ? null : categoryRepository.selectById(equipment.getCategoryId());
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", internal ? equipment.getId() : null);
        map.put("sn", equipment.getSn());
        map.put("name", equipment.getName());
        map.put("categoryName", category == null ? null : category.getName());
        map.put("status", equipment.getStatus());
        map.put("activateDate", format(equipment.getActivateDate()));
        map.put("warrantyEnd", format(equipment.getWarrantyEnd()));
        map.put("description", equipment.getDescription());
        if (internal) {
            map.put("purchaseDate", format(equipment.getPurchaseDate()));
            map.put("price", equipment.getPrice());
            map.put("currentHolderName", equipment.getCurrentHolderName());
            map.put("qrToken", equipment.getQrToken());
        }
        return map;
    }

    /**
     * 取这台设备「此刻该操作的那一单」。
     * <p>一台设备同时存在多张未完结订单是常态：手上这单还没归还，后面已经排了新单。
     * 早期实现取 startDate 最大的一张，会把还没发货的未来预约当成当前单——
     * 员工扫码看到的是下一位客户，客户扫码查到的是别人的归还日期。
     * 现在按业务优先级挑：已在客户手上的 &gt; 租期覆盖今天的 &gt; 最近就要开始的。</p>
     */
    private RentalOrder findActiveOrder(Long equipmentId) {
        List<RentalOrder> orders = rentalOrderRepository.selectList(new LambdaQueryWrapper<RentalOrder>()
                .eq(RentalOrder::getEquipmentId, equipmentId)
                .eq(RentalOrder::getDeleteStatus, false)
                .in(RentalOrder::getStatus, OrderStatusRules.scheduleOccupyingStatuses()));
        LocalDate today = LocalDate.now();
        return orders.stream()
                .min(Comparator
                        .comparingInt((RentalOrder o) -> activeRank(o, today))
                        // 同一档内取租期开始更早的，也就是更该先处理的那一单
                        .thenComparing(RentalOrder::getStartDate,
                                Comparator.nullsLast(Comparator.naturalOrder())))
                .orElse(null);
    }

    /**
     * 用客户凭证反查这台设备上属于他的那一单。
     *
     * <p>可查范围：<b>已发货及之后</b>的状态（含已完结），且租期结束不超过
     * {@link #QUERYABLE_DAYS} 天。理由：</p>
     * <ul>
     *   <li>没发货的单客户手上既没有机器也没有快递单号，没有查询场景，
     *       放进来只会白白扩大手机号后四位的猜测面；</li>
     *   <li>完结之后仍要能查——客户寄回途中、到货后都可能回来确认租期和验机记录；</li>
     *   <li>但不能无限期开放：一台机器跑上百单之后，四位数字的碰撞概率会高到
     *       让「后四位」这个凭证失去意义，所以用时间窗把历史订单关在外面。</li>
     * </ul>
     *
     * <p>快递单号本身够长够唯一，不受上述削弱影响；时间窗主要是为了保护后四位这条路径。</p>
     */
    private RentalOrder findOrderByCredential(Long equipmentId, String credential) {
        String value = credential == null ? "" : credential.trim();
        if (value.isEmpty()) {
            return null;
        }
        LocalDate earliestEnd = LocalDate.now().minusDays(QUERYABLE_DAYS);
        List<RentalOrder> candidates = rentalOrderRepository.selectList(new LambdaQueryWrapper<RentalOrder>()
                        .eq(RentalOrder::getEquipmentId, equipmentId)
                        .eq(RentalOrder::getDeleteStatus, false)
                        .in(RentalOrder::getStatus, QUERYABLE_STATUSES))
                .stream()
                .filter(o -> o.getEndDate() == null || !o.getEndDate().isBefore(earliestEnd))
                .collect(Collectors.toList());
        if (candidates.isEmpty()) {
            return null;
        }

        RentalOrder matched = pickMostRelevant(candidates.stream()
                .filter(o -> credentialMatches(o, value)));
        if (matched != null) {
            return matched;
        }

        // 订单里记的手机号未必就是客户在牛牛免押那边用的号：家人代下单、
        // 或者免押走的是支付宝绑定的另一个号，都很常见。
        // 客户只知道自己办免押时用的号码/证件，所以再拿免押快照兜一次。
        // 放在第二轮是为了省掉一次数据库查询——绝大多数客户第一轮就命中了。
        Map<Long, NiuniuOrderSnapshot> snapshots = loadSnapshots(candidates);
        return pickMostRelevant(candidates.stream()
                .filter(o -> niuniuCredentialMatches(snapshots.get(o.getId()), value)));
    }

    /**
     * 同一个人在这台机器上租过多次时选哪一单：优先还没完结的，其次租期开始最晚的，
     * 也就是客户最可能正在问的那一单。
     */
    private RentalOrder pickMostRelevant(java.util.stream.Stream<RentalOrder> orders) {
        return orders
                .min(Comparator
                        .comparingInt((RentalOrder o) ->
                                OrderStatusRules.COMPLETED.equals(o.getStatus()) ? 1 : 0)
                        .thenComparing(RentalOrder::getStartDate,
                                Comparator.nullsLast(Comparator.reverseOrder())))
                .orElse(null);
    }

    /** 一次查完这批订单的免押快照，避免在过滤里逐单查库 */
    private Map<Long, NiuniuOrderSnapshot> loadSnapshots(List<RentalOrder> orders) {
        List<Long> ids = orders.stream().map(RentalOrder::getId).collect(Collectors.toList());
        if (ids.isEmpty()) {
            return java.util.Collections.emptyMap();
        }
        return niuniuOrderSnapshotRepository.selectList(new LambdaQueryWrapper<NiuniuOrderSnapshot>()
                        .eq(NiuniuOrderSnapshot::getDeleteStatus, false)
                        .in(NiuniuOrderSnapshot::getRentalOrderId, ids))
                .stream()
                .filter(s -> s.getRentalOrderId() != null)
                // 理论上一单一条，真出现重复时保留先查到的那条即可
                .collect(Collectors.toMap(NiuniuOrderSnapshot::getRentalOrderId,
                        java.util.function.Function.identity(), (a, b) -> a));
    }

    /**
     * 免押快照里的手机号凭证：免押手机号、支付宝手机号。
     *
     * <p><b>不含身份证。</b>字段名虽然叫 masked，但实测牛牛只对身份证做脱敏，
     * 而且遮的恰好是尾部（形如 示例****）——星号盖住的正是要比对的后 4 位，
     * 我们这边根本拿不到。两个手机号则是明文回传的，后 4 位可用。</p>
     *
     * <p>身份证走 {@link #credentialMatches} 里我们自己录的那份完整号码。</p>
     */
    private boolean niuniuCredentialMatches(NiuniuOrderSnapshot snapshot, String input) {
        if (snapshot == null) {
            return false;
        }
        return tailMatches(snapshot.getCustomerMobileMasked(), input)
                || tailMatches(snapshot.getCustomerAlipayMobileMasked(), input)
                // 免押号也认快照里这份：订单上的 niuniu_deposit_no 可能还没回填，
                // 但客户在支付宝/牛牛那边看到的就是这个号
                || sameCode(snapshot.getExternalOrderNo(), input);
    }

    /**
     * 比对号码后 4 位。
     *
     * <p>先滤掉分隔符和脱敏星号再取末 4 位；身份证末位可能是 X，所以保留字母并忽略大小写。
     * 取不到 4 位有效字符就直接不匹配，不会误放行。</p>
     */
    private boolean tailMatches(String stored, String input) {
        if (stored == null || input == null) {
            return false;
        }
        String visible = stored.replaceAll("[^0-9Xx]", "");
        if (visible.length() < 4) {
            return false;
        }
        return visible.substring(visible.length() - 4).equalsIgnoreCase(input.trim());
    }

    /** 数字越小越优先 */
    private int activeRank(RentalOrder order, LocalDate today) {
        String status = order.getStatus();
        // 已发货/已送达/退货中：机器就在客户手上或在路上，一定是当前这单
        if (OrderStatusRules.SHIPPED.equals(status)
                || OrderStatusRules.DELIVERED.equals(status)
                || OrderStatusRules.RETURNING.equals(status)) {
            return 0;
        }
        LocalDate start = order.getStartDate();
        LocalDate end = order.getEndDate();
        if (start != null && end != null && !today.isBefore(start) && !today.isAfter(end)) {
            return 1;
        }
        // 还没开始的预约排最后，避免盖过手上正在租的那单
        return start != null && start.isAfter(today) ? 3 : 2;
    }

    private String format(LocalDate date) {
        return date == null ? null : date.format(DAY_FMT);
    }
}
