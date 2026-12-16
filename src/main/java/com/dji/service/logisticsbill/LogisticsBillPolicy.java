package com.dji.service.logisticsbill;

import com.dji.entity.RentalOrder;
import lombok.AllArgsConstructor;
import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 运单匹配和订单写入边界的单一规则源。 */
public final class LogisticsBillPolicy {
    private LogisticsBillPolicy() { }

    public static MatchDecision classify(String waybillNo, List<RentalOrder> candidates) {
        String expected = normalizeWaybill(waybillNo);
        List<RentalOrder> exact = new ArrayList<>();
        if (candidates != null) {
            for (RentalOrder order : candidates) {
                if (order != null && expected.equals(normalizeWaybill(order.getTrackingNoSend()))) exact.add(order);
            }
        }
        if (exact.isEmpty()) return new MatchDecision("UNMATCHED", "NO_EXACT_ORDER", null);
        if (exact.size() > 1) return new MatchDecision("MATCH_CONFLICT", "MULTIPLE_EXACT_ORDERS", null);
        RentalOrder order = exact.get(0);
        if (Boolean.TRUE.equals(order.getDeleteStatus()) || "CANCELLED".equals(order.getStatus()))
            return new MatchDecision("EXCLUDED", "ORDER_TERMINAL", order);
        if (order.getSendCost() == null)
            return new MatchDecision("MANUAL_REVIEW", "NULL_SEND_COST", order);
        if (order.getSendCost().compareTo(BigDecimal.ZERO) != 0)
            return new MatchDecision("EXISTING_COST", "ORDER_ALREADY_HAS_COST", order);
        return new MatchDecision("PENDING_CONFIRMATION", null, order);
    }

    public static String normalizeWaybill(String value) {
        return value == null ? "" : value.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }

    @Data
    @AllArgsConstructor
    public static class MatchDecision {
        private String status;
        private String reasonCode;
        private RentalOrder order;
    }
}
