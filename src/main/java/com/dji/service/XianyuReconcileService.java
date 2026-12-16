package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.common.dto.xianyu.seller.XianyuReconcileCandidate;
import com.dji.common.dto.xianyu.seller.XianyuReconcileCandidatesRequest;
import com.dji.common.dto.xianyu.seller.XianyuReconcileCandidatesResponse;
import com.dji.entity.XianyuSellerAccount;
import com.dji.entity.XianyuSellerOrder;
import com.dji.repository.RentalOrderRepository;
import com.dji.repository.XianyuSellerAccountRepository;
import com.dji.repository.XianyuSellerOrderRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class XianyuReconcileService {
    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 100;
    private static final Set<String> CLOSED_EVIDENCE_KEYS;

    static {
        Set<String> keys = new HashSet<>();
        Collections.addAll(keys, "canceltime", "canceledtime", "cancelledtime", "closetime",
                "closedtime", "refundtime", "refundsuccesstime");
        CLOSED_EVIDENCE_KEYS = Collections.unmodifiableSet(keys);
    }

    private final XianyuSellerAccountRepository accountRepository;
    private final XianyuSellerOrderRepository orderRepository;
    private final RentalOrderRepository rentalOrderRepository;
    private final PlatformMerchantService platformMerchantService;
    private final ObjectMapper objectMapper;

    public XianyuReconcileCandidatesResponse candidates(XianyuReconcileCandidatesRequest request) {
        List<XianyuReconcileCandidate> rows = listCandidates(request);
        XianyuReconcileCandidatesResponse response = new XianyuReconcileCandidatesResponse();
        response.setCandidates(rows);
        if (!rows.isEmpty()) response.setNextCursor(rows.get(rows.size() - 1).getCursor());
        return response;
    }

    public List<XianyuReconcileCandidate> listCandidates(XianyuReconcileCandidatesRequest request) {
        validateRequest(request);
        XianyuSellerAccount account = requireUniqueActiveAccount(request.getSellerName().trim());
        if (account.getPlatformMerchantId() == null
                || platformMerchantService.getById(account.getPlatformMerchantId()) == null) {
            throw new IllegalArgumentException("卖家账号未绑定有效运营商户");
        }

        Long cursor = parseCursor(request.getCursor());
        LambdaQueryWrapper<XianyuSellerOrder> query = new LambdaQueryWrapper<XianyuSellerOrder>()
                .eq(XianyuSellerOrder::getAccountId, account.getId())
                .isNull(XianyuSellerOrder::getRentalOrderId)
                .isNotNull(XianyuSellerOrder::getOrderPaidTime)
                .eq(XianyuSellerOrder::getDeleteStatus, false)
                .lt(cursor != null, XianyuSellerOrder::getId, cursor)
                .orderByDesc(XianyuSellerOrder::getId);
        List<XianyuSellerOrder> orders = orderRepository.selectList(query);
        if (orders == null || orders.isEmpty()) return Collections.emptyList();

        int limit = normalizedLimit(request.getLimit());
        Instant cutoff = Instant.now().minusSeconds(48L * 60L * 60L);
        List<XianyuReconcileCandidate> result = new ArrayList<>();
        for (XianyuSellerOrder order : orders) {
            if (result.size() >= limit) break;
            if (!eligible(order, account, cutoff, cursor)) continue;
            XianyuReconcileCandidate candidate = new XianyuReconcileCandidate();
            candidate.setOrderNo(order.getOrderId().trim());
            candidate.setSellerName(account.getName());
            candidate.setStatusVersion(statusVersion(order));
            candidate.setDiscoveredAt(order.getLastSyncTime() != null
                    ? order.getLastSyncTime() : order.getCreateTime());
            candidate.setCursor(String.valueOf(order.getId()));
            result.add(candidate);
        }
        return result;
    }

    private XianyuSellerAccount requireUniqueActiveAccount(String sellerName) {
        List<XianyuSellerAccount> accounts = accountRepository.selectList(
                new LambdaQueryWrapper<XianyuSellerAccount>()
                        .eq(XianyuSellerAccount::getName, sellerName)
                        .eq(XianyuSellerAccount::getEnabled, true)
                        .eq(XianyuSellerAccount::getDeleteStatus, false));
        if (accounts == null || accounts.isEmpty()) {
            throw new IllegalArgumentException("未找到已启用的卖家账号");
        }
        if (accounts.size() != 1) {
            throw new IllegalArgumentException("卖家店铺名称对应多个账号，拒绝对账");
        }
        return accounts.get(0);
    }

    private boolean eligible(XianyuSellerOrder order, XianyuSellerAccount account,
                             Instant cutoff, Long cursor) {
        if (order == null || order.getId() == null || !StringUtils.hasText(order.getOrderId())) return false;
        if (!account.getId().equals(order.getAccountId())) return false;
        if (Boolean.TRUE.equals(order.getDeleteStatus()) || order.getRentalOrderId() != null) return false;
        if (rentalOrderRepository.findByOrderNo(order.getOrderId().trim()) != null) return false;
        if (cursor != null && order.getId() >= cursor) return false;
        if (!isCurrentPaidWaitShip(order)) return false;
        Instant paidAt = parseInstant(order.getOrderPaidTime());
        if (paidAt == null || paidAt.isBefore(cutoff) || paidAt.isAfter(Instant.now().plusSeconds(300))) return false;
        return true;
    }

    /** Transactional ingest reuses this check after locking the seller snapshot. */
    public boolean isCurrentPaidWaitShip(XianyuSellerOrder order) {
        return order != null
                && hasLifecycleTime(order.getOrderPaidTime())
                && !hasLifecycleTime(order.getOrderConsignTime())
                && !hasLifecycleTime(order.getOrderFinishTime())
                && isPaidWaitShipStatus(order.getOrderStatus())
                && !hasClosedEvidence(order.getRawPayload());
    }

    private static boolean hasLifecycleTime(String value) {
        if (!StringUtils.hasText(value)) return false;
        String text = value.trim();
        return !"0".equals(text) && !"null".equalsIgnoreCase(text);
    }

    static boolean isPaidWaitShipStatus(String status) {
        if (!StringUtils.hasText(status)) return false;
        String compact = status.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
        if (compact.contains("取消") || compact.contains("关闭") || compact.contains("退款")
                || compact.contains("已发货") || compact.contains("已收货")
                || compact.contains("完成") || compact.contains("归还")) return false;
        return "12".equals(compact) || compact.contains("待发货")
                || compact.contains("等待卖家发货") || compact.contains("已付款");
    }

    private boolean hasClosedEvidence(String rawPayload) {
        if (!StringUtils.hasText(rawPayload)) return false;
        try {
            return hasClosedEvidence(objectMapper.readTree(rawPayload));
        } catch (Exception ignored) {
            return true; // malformed evidence is not safe enough for automatic creation
        }
    }

    private boolean hasClosedEvidence(JsonNode node) {
        if (node == null || node.isNull()) return false;
        if (node.isObject()) {
            java.util.Iterator<java.util.Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                java.util.Map.Entry<String, JsonNode> field = fields.next();
                JsonNode value = field.getValue();
                if (CLOSED_EVIDENCE_KEYS.contains(field.getKey().toLowerCase(Locale.ROOT))
                        && isMeaningfulEvidence(value)) return true;
                if (hasClosedEvidence(value)) return true;
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) if (hasClosedEvidence(child)) return true;
        }
        return false;
    }

    private static boolean isMeaningfulEvidence(JsonNode value) {
        if (value == null || value.isNull() || value.isMissingNode()) return false;
        if (value.isBoolean()) return value.asBoolean();
        if (value.isNumber()) return value.asDouble() != 0D;
        if (value.isTextual()) {
            String text = value.asText().trim();
            return !text.isEmpty() && !"0".equals(text) && !"null".equalsIgnoreCase(text);
        }
        if (value.isArray() || value.isObject()) return value.size() > 0;
        return true;
    }

    private static Instant parseInstant(String value) {
        if (!StringUtils.hasText(value)) return null;
        String text = value.trim();
        if (text.matches("\\d{10,13}")) {
            try {
                long raw = Long.parseLong(text);
                return Instant.ofEpochMilli(text.length() <= 10 ? raw * 1000L : raw);
            } catch (RuntimeException ignored) {
                return null;
            }
        }
        try { return Instant.parse(text); } catch (DateTimeParseException ignored) { }
        try { return OffsetDateTime.parse(text).toInstant(); } catch (DateTimeParseException ignored) { }
        for (DateTimeFormatter formatter : new DateTimeFormatter[]{
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
                DateTimeFormatter.ISO_LOCAL_DATE_TIME}) {
            try {
                return LocalDateTime.parse(text, formatter).atZone(ZoneId.systemDefault()).toInstant();
            } catch (DateTimeParseException ignored) { }
        }
        return null;
    }

    private static String statusVersion(XianyuSellerOrder order) {
        String material = String.valueOf(order.getId()) + "\n" + nullToEmpty(order.getOrderStatus())
                + "\n" + nullToEmpty(order.getOrderPaidTime()) + "\n"
                + nullToEmpty(order.getOrderConsignTime()) + "\n" + nullToEmpty(order.getOrderFinishTime())
                + "\n" + String.valueOf(order.getModifyTime())
                + "\n" + nullToEmpty(order.getRawPayload());
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(material.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(64);
            for (byte value : digest) out.append(String.format("%02x", value & 0xff));
            return out.toString();
        } catch (Exception e) {
            throw new IllegalStateException("生成对账状态版本失败", e);
        }
    }

    private static void validateRequest(XianyuReconcileCandidatesRequest request) {
        if (request == null || !StringUtils.hasText(request.getSellerName())
                || request.getSellerName().trim().length() > 128) {
            throw new IllegalArgumentException("卖家店铺名称无效");
        }
        if (!StringUtils.hasText(request.getAgentAccountId())
                || request.getAgentAccountId().trim().length() > 100) {
            throw new IllegalArgumentException("Agent 账号标识无效");
        }
    }

    private static int normalizedLimit(Integer limit) {
        if (limit == null) return DEFAULT_LIMIT;
        if (limit < 1 || limit > MAX_LIMIT) throw new IllegalArgumentException("limit 必须在 1-100 之间");
        return limit;
    }

    private static Long parseCursor(String cursor) {
        if (!StringUtils.hasText(cursor)) return null;
        try {
            long value = Long.parseLong(cursor.trim());
            if (value <= 0) throw new NumberFormatException();
            return value;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("cursor 无效");
        }
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
