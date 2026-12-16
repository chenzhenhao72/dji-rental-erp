package com.dji.service;

import com.dji.common.OrderStatusRules;
import com.dji.entity.EquipmentDirectShipPlan;
import com.dji.entity.RentalOrder;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * The single definition of a planned tenant-to-tenant handoff.
 * A database row is not enough: it has to occupy a real shared return/send day,
 * which is exactly the deep-green state shown by the schedule board.
 */
public final class DirectShipHandoffPolicy {
    public static final int MIN_FULL_TRANSIT_DAYS = 2;
    public static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    /** 截止 18:00（含）仍可将当天作为第一天运输日。 */
    public static final LocalTime SAME_DAY_DISPATCH_CUTOFF = LocalTime.of(18, 0);

    private DirectShipHandoffPolicy() {
    }

    public static Evaluation evaluate(EquipmentDirectShipPlan plan, RentalOrder from, RentalOrder to) {
        if (plan == null || !EquipmentDirectShipPlanService.PLANNED.equals(plan.getStatus())
                || Boolean.TRUE.equals(plan.getDeleteStatus())) {
            return Evaluation.invalid("直发计划已失效");
        }
        if (from == null || to == null || from.getId() == null || to.getId() == null
                || !Objects.equals(plan.getFromOrderId(), from.getId())
                || !Objects.equals(plan.getToOrderId(), to.getId())
                || plan.getEquipmentId() == null
                || !Objects.equals(plan.getEquipmentId(), from.getEquipmentId())
                || !Objects.equals(plan.getEquipmentId(), to.getEquipmentId())) {
            return Evaluation.invalid("直发计划与订单或设备不一致");
        }
        if (Boolean.TRUE.equals(from.getDeleteStatus()) || Boolean.TRUE.equals(to.getDeleteStatus())
                || !OrderStatusRules.occupiesSchedule(from.getStatus())
                || !OrderStatusRules.occupiesSchedule(to.getStatus())) {
            return Evaluation.invalid("直发关联订单已不处于有效排期");
        }
        if (from.getEndDate() == null || to.getStartDate() == null || !to.getStartDate().isAfter(from.getEndDate())) {
            return Evaluation.invalid("直发前后租期不连续");
        }
        if (hasOrdinaryReturnStarted(from)) {
            return Evaluation.invalid("上一单已登记普通寄回");
        }
        int returnDays = days(from.getReturnEstimateDays());
        int sendDays = days(to.getSendEstimateDays());
        int fullGapDays = (int) ChronoUnit.DAYS.between(from.getEndDate(), to.getStartDate()) - 1;
        int requiredDays = Math.max(MIN_FULL_TRANSIT_DAYS,
                Math.max(plan.getMinTransportDays() == null ? 0 : Math.max(0, plan.getMinTransportDays()),
                        Math.max(returnDays, sendDays)));
        if (fullGapDays < requiredDays) {
            return Evaluation.invalid("直发运输预留不足");
        }
        // Green exists only when the return and the next outbound buffers share at least one calendar day.
        // A long vacant gap means warehouse return + warehouse dispatch are both feasible, not a direct handoff.
        LocalDate returnEnd = from.getEndDate().plusDays(returnDays);
        LocalDate sendStart = to.getStartDate().minusDays(sendDays);
        if (returnDays <= 0 || sendDays <= 0 || returnEnd.isBefore(sendStart)) {
            return Evaluation.invalid("前后物流缓冲没有重合，不是绿色直发交接");
        }
        return Evaluation.valid(fullGapDays, requiredDays, returnEnd, sendStart);
    }

    public static boolean isGreenPlannedHandoff(EquipmentDirectShipPlan plan, RentalOrder from, RentalOrder to) {
        return evaluate(plan, from, to).isValid();
    }

    /**
     * A normal return has started once a return waybill/time is recorded or the order enters RETURNING.
     * Executed tenant-to-tenant handoffs intentionally write the same fields, and remain protected by
     * directShipToOrderId instead of being treated as a warehouse return.
     */
    public static boolean hasOrdinaryReturnStarted(RentalOrder order) {
        if (order == null || order.getDirectShipToOrderId() != null) return false;
        if (order.getTrackingNoReturn() != null && !order.getTrackingNoReturn().trim().isEmpty()) return true;
        if (order.getReturnTime() != null) return true;
        return "RETURNING".equalsIgnoreCase(order.getStatus());
    }

    /**
     * An executed handoff occupies the physical equipment continuously between rentals,
     * even when a same-day delivery records zero transit days on both orders.
     */
    public static boolean occupiesExecutedDirectShipGap(RentalOrder from, RentalOrder to, LocalDate day) {
        return day != null && isExecutedDirectShipLink(from, to)
                && day.isAfter(from.getEndDate()) && day.isBefore(to.getStartDate());
    }

    /** Whether both endpoint rows describe the same persisted, physically executed handoff. */
    public static boolean isExecutedDirectShipLink(RentalOrder from, RentalOrder to) {
        if (from == null || to == null || from.getId() == null || to.getId() == null
                || Boolean.TRUE.equals(from.getDeleteStatus()) || Boolean.TRUE.equals(to.getDeleteStatus())
                || !isExecutedEndpointStatus(from.getStatus()) || !isExecutedEndpointStatus(to.getStatus())
                || !Objects.equals(from.getDirectShipToOrderId(), to.getId())
                || from.getEquipmentId() == null
                || !Objects.equals(from.getEquipmentId(), to.getEquipmentId())
                || from.getEndDate() == null || to.getStartDate() == null
                || from.getDirectShipAt() == null || to.getSendTime() == null) {
            return false;
        }
        LocalDate dispatchDate = from.getDirectShipAt().toLocalDate();
        return !dispatchDate.isBefore(from.getEndDate()) && dispatchDate.isBefore(to.getStartDate());
    }

    private static boolean isExecutedEndpointStatus(String status) {
        return OrderStatusRules.occupiesSchedule(status) || OrderStatusRules.COMPLETED.equals(status);
    }

    /** Days available from a real dispatch moment to the next rental start. */
    public static int availableTransitDays(LocalDate dispatchDate, LocalDate nextStart, LocalDateTime dispatchAt) {
        if (dispatchDate == null || nextStart == null || !nextStart.isAfter(dispatchDate)) return 0;
        int days = (int) ChronoUnit.DAYS.between(dispatchDate, nextStart);
        if (dispatchAt != null && dispatchDate.equals(dispatchAt.toLocalDate())
                && dispatchAt.toLocalTime().isAfter(SAME_DAY_DISPATCH_CUTOFF)) {
            days--;
        }
        return Math.max(0, days);
    }

    /**
     * A planned pair is only a direct handoff when it remains adjacent on this equipment.
     * An order inserted between its endpoints must restore normal warehouse logistics instead of
     * leaving an old plan row to authorize a shipment.
     */
    public static boolean hasInterveningOccupancy(RentalOrder from, RentalOrder to,
                                                   Iterable<RentalOrder> schedulingOrders) {
        if (from == null || to == null || schedulingOrders == null
                || from.getEquipmentId() == null || from.getStartDate() == null || to.getEndDate() == null) {
            return false;
        }
        for (RentalOrder candidate : schedulingOrders) {
            if (candidate == null || candidate.getId() == null
                    || Objects.equals(candidate.getId(), from.getId())
                    || Objects.equals(candidate.getId(), to.getId())
                    || !Objects.equals(from.getEquipmentId(), candidate.getEquipmentId())
                    || Boolean.TRUE.equals(candidate.getDeleteStatus())
                    || !OrderStatusRules.occupiesSchedule(candidate.getStatus())
                    || candidate.getStartDate() == null || candidate.getEndDate() == null) {
                continue;
            }
            // Any third active rental intersecting the span between the two endpoints means
            // the saved pair is no longer the green adjacent handoff shown by the board.
            if (!candidate.getEndDate().isBefore(from.getStartDate())
                    && !candidate.getStartDate().isAfter(to.getEndDate())) {
                return true;
            }
        }
        return false;
    }

    private static int days(Integer value) {
        return value == null ? 0 : Math.max(0, value);
    }

    public static final class Evaluation {
        private final boolean valid;
        private final String reason;
        private final int fullGapDays;
        private final int requiredDays;
        private final LocalDate returnEnd;
        private final LocalDate sendStart;

        private Evaluation(boolean valid, String reason, int fullGapDays, int requiredDays,
                           LocalDate returnEnd, LocalDate sendStart) {
            this.valid = valid;
            this.reason = reason;
            this.fullGapDays = fullGapDays;
            this.requiredDays = requiredDays;
            this.returnEnd = returnEnd;
            this.sendStart = sendStart;
        }

        static Evaluation valid(int fullGapDays, int requiredDays, LocalDate returnEnd, LocalDate sendStart) {
            return new Evaluation(true, null, fullGapDays, requiredDays, returnEnd, sendStart);
        }

        static Evaluation invalid(String reason) {
            return new Evaluation(false, reason, 0, 0, null, null);
        }

        public boolean isValid() { return valid; }
        public String getReason() { return reason; }
        public int getFullGapDays() { return fullGapDays; }
        public int getRequiredDays() { return requiredDays; }
        public LocalDate getReturnEnd() { return returnEnd; }
        public LocalDate getSendStart() { return sendStart; }
    }
}
