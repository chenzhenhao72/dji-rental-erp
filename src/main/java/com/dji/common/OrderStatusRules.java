package com.dji.common;

/**
 * 租赁订单状态流转规则（纯规则，无 I/O）。
 * <p>PENDING → CONFIRMED → SHIPPED → DELIVERED → RETURNING → COMPLETED，任意在途可 CANCELLED。</p>
 */
public final class OrderStatusRules {

    public static final String PENDING = "PENDING";
    public static final String CONFIRMED = "CONFIRMED";
    public static final String SHIPPED = "SHIPPED";
    public static final String DELIVERED = "DELIVERED";
    public static final String RETURNING = "RETURNING";
    public static final String COMPLETED = "COMPLETED";
    public static final String CANCELLED = "CANCELLED";

    private OrderStatusRules() {
    }

    public static boolean isTransitionAllowed(String fromStatus, String toStatus) {
        if (fromStatus == null || toStatus == null) {
            return false;
        }
        switch (fromStatus) {
            case PENDING:
                return CONFIRMED.equals(toStatus) || CANCELLED.equals(toStatus);
            case CONFIRMED:
                return SHIPPED.equals(toStatus) || CANCELLED.equals(toStatus);
            case SHIPPED:
                return DELIVERED.equals(toStatus) || CANCELLED.equals(toStatus);
            case DELIVERED:
                return RETURNING.equals(toStatus) || CANCELLED.equals(toStatus);
            case RETURNING:
                return COMPLETED.equals(toStatus) || CANCELLED.equals(toStatus);
            default:
                return false;
        }
    }

    public static boolean isInflight(String status) {
        return CONFIRMED.equals(status)
                || SHIPPED.equals(status)
                || DELIVERED.equals(status)
                || RETURNING.equals(status)
                || "SENT".equals(status); // 兼容历史 SENT
    }

    /** Fulfilled but not verified returned; SENT is the historical SHIPPED alias. */
    public static boolean requiresReturnVerification(String status) {
        return SHIPPED.equalsIgnoreCase(status) || "SENT".equalsIgnoreCase(status)
                || DELIVERED.equalsIgnoreCase(status) || RETURNING.equalsIgnoreCase(status);
    }

    public static boolean isTerminal(String status) {
        return COMPLETED.equals(status) || CANCELLED.equals(status);
    }

    /** 占用档期（冲突校验 / 推荐 / 看板 / 优化）：仅确认后的履约状态占档。 */
    public static boolean occupiesSchedule(String status) {
        return isInflight(status);
    }

    /** 设备视为「在租」：已确认后的在途状态（不含 PENDING，与订单驱动同步一致） */
    public static boolean isActivelyRented(String status) {
        return isInflight(status);
    }

    /** MyBatis 查询统一使用的确认后占档状态。 */
    public static java.util.Set<String> scheduleOccupyingStatuses() {
        return java.util.Collections.unmodifiableSet(new java.util.LinkedHashSet<>(java.util.Arrays.asList(
                CONFIRMED, SHIPPED, DELIVERED, RETURNING, "SENT")));
    }
}
