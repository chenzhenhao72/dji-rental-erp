package com.dji.service;

import com.dji.common.dto.xianyu.seller.SoldOrderDetailResponse;
import com.dji.common.dto.xianyu.seller.XianyuPaymentVerifyRequest;
import com.dji.entity.XianyuSellerAccount;
import com.dji.exception.SellerPermissionDeniedException;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Read-only verification of one realtime event, not a seller order scan or repair queue. */
@Service
@RequiredArgsConstructor
public class XianyuPaymentVerificationService {
    private final XianyuAgentShopResolver shopResolver;
    private final XianyuSellerMtopClient mtop;
    private final XianyuSellerOrderService orders;

    public Map<String, Object> verify(XianyuPaymentVerifyRequest request) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("approved", false); out.put("retryable", false);
        out.put("lifecycle", "UNKNOWN"); out.put("ownership", "UNVERIFIED");
        out.put("verifiedAt", Instant.now().toString());
        if (request == null || !trim(request.getOrderNo()).matches("[0-9]{19}")
                || trim(request.getAgentAccountId()).isEmpty() || request.getAgentAccountId().length() > 100
                || trim(request.getSellerName()).isEmpty()) return fail(out, "invalid_request", false);
        out.put("orderNo", request.getOrderNo().trim());
        out.put("agentAccountId", request.getAgentAccountId().trim());
        out.put("sellerName", request.getSellerName().trim());
        XianyuAgentShopResolver.Shop shop;
        try {
            shop = shopResolver.resolve(request.getSellerName(), request.getExpectedOwnerUsername());
        } catch (IllegalArgumentException e) {
            return fail(out, e.getMessage(), false); // resolver messages are fixed error codes only
        }
        out.put("ownerUsername", shop.getOwnerUsername());
        XianyuSellerAccount account = shop.getAccount();
        try {
            mtop.ensureAccountSessionLoaded(account.getId(), account.getCookie());
            Map<String, Object> identity = mtop.verifyAccountSession(account.getId());
            String observed = identity == null ? "" : trim((String) identity.get("displayName"));
            if (observed.isEmpty() && identity != null) observed = trim((String) identity.get("displayNick"));
            if (observed.isEmpty()) return fail(out, "seller_identity_unavailable", true);
            if (!request.getSellerName().trim().equals(observed)) {
                return fail(out, "seller_identity_mismatch", false);
            }
            SoldOrderDetailResponse detail = orders.getSoldOrderDetail(account, request.getOrderNo());
            JsonNode raw = detail == null ? null : detail.getRaw();
            if (raw == null || raw.isNull()) return fail(out, "seller_order_unavailable", true);
            JsonNode common = raw.path("module").path("merchantCommonData");
            String orderId = text(common, "orderId");
            if (orderId.isEmpty()) orderId = text(raw, "tid");
            if (orderId.isEmpty()) return fail(out, "order_identity_unavailable", true);
            if (!request.getOrderNo().equals(orderId)) return fail(out, "order_identity_mismatch", false);
            out.put("ownership", "MATCHED");
            String lifecycle = lifecycle(common);
            out.put("lifecycle", lifecycle);
            out.put("verifiedAt", Instant.now().toString());
            if (!"PAID_WAIT_SHIP".equals(lifecycle)) {
                return fail(out, "UNKNOWN".equals(lifecycle) ? "order_lifecycle_unknown" : "order_not_paid_wait_ship",
                        "UNKNOWN".equals(lifecycle));
            }
            out.put("approved", true); out.put("evidence", "seller_exact_order");
            return out;
        } catch (SellerPermissionDeniedException e) {
            return fail(out, "seller_permission_denied", false);
        } catch (Exception e) {
            return fail(out, "seller_session_unavailable", true);
        }
    }

    static String lifecycle(JsonNode common) {
        String state = text(common, "orderStatus").replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
        if (common.path("inRefund").asBoolean(false) || meaningful(common, "refundTime")
                || meaningful(common, "closeTime") || meaningful(common, "cancelTime")
                || state.contains("关闭") || state.contains("取消") || state.contains("退款")) return "CLOSED";
        if (meaningful(common, "finishTime") || meaningful(common, "endTime")
                || state.contains("完成") || state.contains("成功") || "22".equals(state)) return "COMPLETED";
        if (meaningful(common, "consignTime") || state.contains("已发货") || state.contains("待收货")
                || "21".equals(state)) return "SHIPPED";
        if (state.contains("待付款") || state.contains("等待买家付款")) return "WAIT_PAY";
        if (meaningful(common, "paySuccessTime") && ("12".equals(state)
                || state.contains("待发货") || state.contains("等待卖家发货") || "已付款".equals(state))) {
            return "PAID_WAIT_SHIP";
        }
        return "UNKNOWN";
    }

    private static boolean meaningful(JsonNode node, String key) {
        String value = text(node, key);
        return !value.isEmpty() && !"0".equals(value) && !"null".equalsIgnoreCase(value) && !"false".equalsIgnoreCase(value);
    }
    private static String text(JsonNode node, String key) {
        JsonNode value = node.path(key);
        return value.isValueNode() && !value.isNull() && !value.isBoolean() ? value.asText("").trim() : "";
    }
    private static String trim(String value) { return value == null ? "" : value.trim(); }
    private static Map<String, Object> fail(Map<String, Object> out, String code, boolean retryable) {
        out.put("error", code); out.put("retryable", retryable); return out;
    }
}
