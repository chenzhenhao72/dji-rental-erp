package com.dji.service;

import com.dji.common.OrderStatusRules;
import com.dji.entity.Equipment;
import com.dji.entity.RentalOrder;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * 设备档期推荐的纯计算器。
 *
 * <p>这里不访问数据库，推荐查询和保存前复核都把同一份设备、订单和临时占用交给它，
 * 避免页面认为可用而提交时又使用另一套日期口径。</p>
 */
@Component
public class EquipmentRecommendationEvaluator {

    private static final int MIN_DIRECT_SHIP_FULL_DAYS = 2;

    public Assessment evaluate(Equipment equipment, List<RentalOrder> sourceOrders,
                               Request request, LocalDate today) {
        Assessment result = new Assessment();
        result.setEquipment(equipment);
        if (equipment == null || equipment.getId() == null || Boolean.TRUE.equals(equipment.getDeleteStatus())) {
            return result.block("DEVICE_MISSING", "设备不存在或已删除");
        }
        if ("MAINTENANCE".equalsIgnoreCase(equipment.getStatus())
                || "BROKEN".equalsIgnoreCase(equipment.getStatus())
                || "DISABLED".equalsIgnoreCase(equipment.getStatus())
                || "SOLD".equalsIgnoreCase(equipment.getStatus())) {
            return result.block("DEVICE_UNAVAILABLE", "设备正在维修或已停用");
        }
        if (request == null || request.getStartDate() == null || request.getEndDate() == null
                || request.getEndDate().isBefore(request.getStartDate())) {
            return result.block("INVALID_RENTAL_PERIOD", "租期不完整");
        }

        List<ScheduleBlock> blocks = new ArrayList<>();
        // 已实际直发的 from -> to 关系在计划执行后不再位于 planned 表中，
        // 仍须单独保留作不可插入的物理交接边。该集合不参与一般档期排序，
        // 因而不会把已完结订单重新当作可占用排程。
        List<ScheduleBlock> directLinkBlocks = new ArrayList<>();
        if (sourceOrders != null) {
            for (RentalOrder order : sourceOrders) {
                if (isDirectLinkOrder(order, equipment.getId())) {
                    directLinkBlocks.add(ScheduleBlock.of(order));
                }
                if (isSchedulingOrder(order, equipment.getId(), request.getExcludeOrderId())) {
                    ScheduleBlock block = ScheduleBlock.of(order);
                    Long protectedTarget = request.getProtectedDirectShipEdges().get(order.getId());
                    if (protectedTarget != null) block.setDirectShipToOrderId(protectedTarget);
                    blocks.add(block);
                }
            }
        }
        if (request.getTemporaryOccupancies() != null) {
            for (TemporaryOccupancy temporary : request.getTemporaryOccupancies()) {
                if (temporary == null || !Objects.equals(equipment.getId(), temporary.getEquipmentId())
                        || temporary.getStartDate() == null || temporary.getEndDate() == null) continue;
                blocks.add(ScheduleBlock.of(temporary));
            }
        }
        blocks.sort(Comparator.comparing(ScheduleBlock::getStartDate)
                .thenComparing(ScheduleBlock::getEndDate)
                .thenComparing(b -> b.getOrderId() == null ? Long.MAX_VALUE : b.getOrderId()));

        for (ScheduleBlock block : blocks) {
            if (overlaps(request.getStartDate(), request.getEndDate(), block.getStartDate(), block.getEndDate())) {
                return result.blockOverlap(block);
            }
        }
        if (insertsIntoProtectedDirectShipEdge(directLinkBlocks, request)) {
            return result.block("DIRECT_SHIP_CHAIN_PROTECTED", "前后订单已有生效直发链路，不能静默插入新订单");
        }

        ScheduleBlock previous = blocks.stream()
                .filter(b -> b.getEndDate().isBefore(request.getStartDate()))
                .max(Comparator.comparing(ScheduleBlock::getEndDate)
                        .thenComparing(b -> b.getOrderId() == null ? Long.MIN_VALUE : b.getOrderId()))
                .orElse(null);
        ScheduleBlock next = blocks.stream()
                .filter(b -> b.getStartDate().isAfter(request.getEndDate()))
                .min(Comparator.comparing(ScheduleBlock::getStartDate)
                        .thenComparing(b -> b.getOrderId() == null ? Long.MAX_VALUE : b.getOrderId()))
                .orElse(null);

        result.setPrevious(previous == null || previous.isTemporary() ? null : previous.getOrder());
        result.setNext(next == null || next.isTemporary() ? null : next.getOrder());
        result.setPreviousTemporary(previous != null && previous.isTemporary());
        result.setNextTemporary(next != null && next.isTemporary());
        result.setPreviousTemporaryKey(previous != null && previous.isTemporary() ? previous.getTemporaryKey() : null);
        result.setNextTemporaryKey(next != null && next.isTemporary() ? next.getTemporaryKey() : null);
        result.setPreviousTemporaryStartDate(previous != null && previous.isTemporary() ? previous.getStartDate() : null);
        result.setPreviousTemporaryEndDate(previous != null && previous.isTemporary() ? previous.getEndDate() : null);
        result.setNextTemporaryStartDate(next != null && next.isTemporary() ? next.getStartDate() : null);
        result.setNextTemporaryEndDate(next != null && next.isTemporary() ? next.getEndDate() : null);
        result.setBoundedGap(previous != null && next != null);
        result.setNoNextOrder(next == null);

        boolean previousOrdinaryReturnStarted = previous != null && !previous.isTemporary()
                && DirectShipHandoffPolicy.hasOrdinaryReturnStarted(previous.getOrder());
        Boundary previousBoundary = previous == null
                ? Boundary.opening()
                : evaluateBoundary(previous.getEndDate(), request.getStartDate(), previous.getReturnDays(),
                normalizeDays(request.getSendEstimateDays()), !previousOrdinaryReturnStarted);
        if (!previousBoundary.isFeasible()) {
            return result.block(previousOrdinaryReturnStarted
                            ? "PREVIOUS_RETURN_STARTED_TRANSPORT_INSUFFICIENT" : "PREVIOUS_TRANSPORT_INSUFFICIENT",
                    previous == null ? "距计划起租时间的发货预留不足"
                            : previousOrdinaryReturnStarted
                            ? "上一单已登记寄回，无法直发且回仓转寄时间不足"
                            : "距上一单运输时间不足，回仓转寄和直发均不可行");
        }
        // The immediately preceding delivered order may still hand the device directly to this order.
        // Only a mandatory direct handoff gets past the overdue guard; warehouse-capable long gaps remain blocked.
        if (!request.isCalendarOnly() && hasUnverifiedOverdueBeforeRequest(blocks, request, today,
                previousBoundary.isDirectShip() ? previous : null)) {
            return result.block("OVERDUE_UNRETURNED", "存在已逾期且尚未确认归还的订单，暂不推荐该设备");
        }
        // 历史空档只能证明上一单与本单之间曾经有足够间隔，不能替代“从今天起还来得及发货”。
        // 回仓方案只需要本单去程；直发方案仍采用 max(2天、上一单回程、本单去程)。
        int currentOutboundDays = previousBoundary.isDirectShip()
                ? previousBoundary.getRequiredDays()
                : normalizeDays(request.getSendEstimateDays());
        Boundary currentOutbound = evaluateOpeningBoundary(today, request.getStartDate(), currentOutboundDays,
                request.isInitialDispatchCompleted(), request.getEvaluationTime());
        if (!currentOutbound.isFeasible() && previousBoundary.isDirectShip()
                && !previousBoundary.isDirectShipMandatory()) {
            // 直发只是同成本下的少一次寄递建议；若从今天起已不够直发至少两整天，
            // 但仍够仓库发出本单，就回退到可行的回仓转寄，而不是误淘汰整台设备。
            Boundary warehouseCurrent = evaluateOpeningBoundary(today, request.getStartDate(),
                    normalizeDays(request.getSendEstimateDays()), request.isInitialDispatchCompleted(),
                    request.getEvaluationTime());
            if (warehouseCurrent.isFeasible()) {
                previousBoundary = Boundary.warehouse(previousBoundary.getGapDays(),
                        normalizeDays(previous.getReturnDays()) + normalizeDays(request.getSendEstimateDays()));
                currentOutbound = warehouseCurrent;
            }
        }
        if (!currentOutbound.isFeasible()) {
            return result.block("OUTBOUND_LEAD_TIME_INSUFFICIENT", "距计划起租时间的发货预留不足");
        }
        Boundary nextBoundary = next == null ? Boundary.opening() : evaluateBoundary(
                request.getEndDate(), next.getStartDate(), normalizeDays(request.getReturnEstimateDays()),
                next.getSendDays(), !request.isDirectSourceOrdinaryReturnStarted());
        if (!nextBoundary.isFeasible()) {
            return result.block("NEXT_TRANSPORT_INSUFFICIENT", "距下一单运输时间不足，回仓转寄和直发均不可行");
        }

        result.setEligible(true);
        result.setPreviousDirectShipRequired(previousBoundary.isDirectShip());
        result.setNextDirectShipRequired(nextBoundary.isDirectShip());
        result.setPreviousDirectShipMandatory(previousBoundary.isDirectShipMandatory());
        result.setNextDirectShipMandatory(nextBoundary.isDirectShipMandatory());
        result.setPreviousTransportDays(previousBoundary.getRequiredDays());
        result.setNextTransportDays(nextBoundary.getRequiredDays());
        result.setPreviousRemainingDays(previousBoundary.getRemainingDays());
        result.setNextRemainingDays(nextBoundary.getRemainingDays());
        result.setTotalRemainingDays(previousBoundary.getRemainingDays() + nextBoundary.getRemainingDays());
        result.setExpectedShipmentCount(previousBoundary.getShipmentCount() + nextBoundary.getShipmentCount());
        result.setPreviousGapDays(previousBoundary.getGapDays());
        result.setReasonText(reasonFor(result));
        return result;
    }

    public List<Assessment> rank(List<Assessment> assessments) {
        if (assessments == null) return Collections.emptyList();
        return assessments.stream().filter(Assessment::isEligible)
                .sorted(Comparator
                        .comparing(Assessment::isBoundedGap).reversed()
                        .thenComparing(a -> a.getPrevious() != null || a.isPreviousTemporary()
                                || a.getNext() != null || a.isNextTemporary(), Comparator.reverseOrder())
                        .thenComparingInt(Assessment::getTotalRemainingDays)
                        .thenComparingInt(Assessment::getExpectedShipmentCount)
                        .thenComparingInt(Assessment::getPreviousGapDays)
                        .thenComparing(a -> a.getEquipment().getId()))
                .collect(Collectors.toList());
    }

    private static Boundary evaluateBoundary(LocalDate fromEnd, LocalDate toStart,
                                               int fromReturnDays, int toSendDays, boolean allowDirect) {
        int gap = (int) ChronoUnit.DAYS.between(fromEnd, toStart) - 1;
        int warehouseRequired = normalizeDays(fromReturnDays) + normalizeDays(toSendDays);
        int directRequired = Math.max(MIN_DIRECT_SHIP_FULL_DAYS,
                Math.max(normalizeDays(fromReturnDays), normalizeDays(toSendDays)));
        boolean warehouseFeasible = gap >= warehouseRequired;
        boolean directFeasible = allowDirect && gap >= directRequired;
        if (!warehouseFeasible && !directFeasible) {
            return Boundary.blocked(gap, Math.min(warehouseRequired, directRequired));
        }
        // 排名先看扣除运输后的剩余空闲天数，再看寄递次数。只有两种方案占用
        // 相同天数时，才以直发少一次寄递作为决胜项。
        // A tenant handoff is only meaningful when the return and next-send buffers actually overlap.
        // When the warehouse path fits the whole gap, the board has no green handoff segment and the
        // operation must remain ordinary return + warehouse dispatch.
        if (directFeasible && !warehouseFeasible) {
            return Boundary.direct(gap, directRequired, true);
        }
        return Boundary.warehouse(gap, warehouseRequired);
    }

    private static boolean isSchedulingOrder(RentalOrder order, Long equipmentId, Long excludeOrderId) {
        return order != null && Objects.equals(equipmentId, order.getEquipmentId())
                && !Boolean.TRUE.equals(order.getDeleteStatus())
                && OrderStatusRules.occupiesSchedule(order.getStatus())
                && (excludeOrderId == null || !excludeOrderId.equals(order.getId()))
                && order.getStartDate() != null && order.getEndDate() != null;
    }

    private static boolean isDirectLinkOrder(RentalOrder order, Long equipmentId) {
        return order != null && Objects.equals(equipmentId, order.getEquipmentId())
                && !Boolean.TRUE.equals(order.getDeleteStatus())
                && !"CANCELLED".equalsIgnoreCase(order.getStatus())
                && order.getStartDate() != null && order.getEndDate() != null;
    }

    private static boolean overlaps(LocalDate aStart, LocalDate aEnd, LocalDate bStart, LocalDate bEnd) {
        return !aStart.isAfter(bEnd) && !aEnd.isBefore(bStart);
    }

    private static int normalizeDays(Integer value) {
        return value == null ? 1 : Math.max(0, value);
    }

    private static Boundary evaluateOpeningBoundary(LocalDate today, LocalDate startDate, int sendDays,
                                                    boolean initialDispatchCompleted, LocalDateTime evaluationTime) {
        if (today == null || startDate == null) return Boundary.opening();
        // 已发货订单编辑租期时，去程寄件已经发生，不能再按“尚未寄出”的窗口二次扣减。
        if (initialDispatchCompleted) return Boundary.opening();
        // 仅未来起租单需要预留尚未发生的寄件时间；历史/当日起租单可能是
        // 编辑或补录，仍由状态和实际发货流程处理，不能被推荐页误判为不可排。
        if (!startDate.isAfter(today)) return Boundary.opening();
        // 今日即可从仓库寄出：17日发出、19日起租正好预留2天。
        // 这不是两张订单之间的完整空档，不能再排除今日。
        int availableDays = DirectShipHandoffPolicy.availableTransitDays(today, startDate, evaluationTime);
        if (availableDays < sendDays) return Boundary.blocked(availableDays, sendDays);
        return Boundary.opening();
    }

    private static boolean hasUnverifiedOverdueBeforeRequest(List<ScheduleBlock> blocks, Request request,
                                                              LocalDate today, ScheduleBlock directCandidate) {
        if (today == null) return false;
        return blocks.stream().anyMatch(block -> block != directCandidate && !block.isTemporary()
                && block.getEndDate().isBefore(request.getStartDate())
                && block.isUnverifiedOverdue(today));
    }

    private static boolean insertsIntoProtectedDirectShipEdge(List<ScheduleBlock> directLinkBlocks, Request request) {
        // 待执行计划的端点正在被编辑时，以本次租期重新评估该边；它不是第三张插单。
        // 已实际执行的直发边不可被编辑静默拆开，仍按物理交接链严格保护。
        if (request.getProtectedDirectShipEdges() != null) {
            for (java.util.Map.Entry<Long, Long> edge : request.getProtectedDirectShipEdges().entrySet()) {
                if (isEditedEndpoint(edge.getKey(), edge.getValue(), request.getExcludeOrderId())) continue;
                if (insertsInsideEdge(directLinkBlocks, request, edge.getKey(), edge.getValue())) return true;
            }
        }
        for (ScheduleBlock block : directLinkBlocks) {
            if (block.getOrderId() != null && block.getDirectShipToOrderId() != null) {
                if (insertsInsideEdge(directLinkBlocks, request,
                        block.getOrderId(), block.getDirectShipToOrderId())) return true;
            }
        }
        return false;
    }

    private static boolean isEditedEndpoint(Long fromOrderId, Long toOrderId, Long excludeOrderId) {
        return excludeOrderId != null
                && (Objects.equals(excludeOrderId, fromOrderId) || Objects.equals(excludeOrderId, toOrderId));
    }

    private static boolean insertsInsideEdge(List<ScheduleBlock> blocks, Request request,
                                             Long fromOrderId, Long toOrderId) {
        ScheduleBlock from = findOrderBlock(blocks, fromOrderId);
        ScheduleBlock to = findOrderBlock(blocks, toOrderId);
        return from != null && to != null && from.getEndDate() != null && to.getStartDate() != null
                && request.getStartDate().isAfter(from.getEndDate())
                && request.getEndDate().isBefore(to.getStartDate());
    }

    private static ScheduleBlock findOrderBlock(List<ScheduleBlock> blocks, Long orderId) {
        if (orderId == null) return null;
        for (ScheduleBlock block : blocks) {
            if (Objects.equals(orderId, block.getOrderId())) return block;
        }
        return null;
    }

    private static String reasonFor(Assessment assessment) {
        List<String> reasons = new ArrayList<>();
        if (assessment.isBoundedGap()) {
            reasons.add("填入前后订单之间的有限空档");
            reasons.add("保留其他设备的长租空档");
        } else if (assessment.getPrevious() != null || assessment.isPreviousTemporary()) {
            reasons.add("紧密衔接上一单");
            reasons.add("后续暂无订单");
        } else {
            reasons.add("当前无相邻订单，作为后备设备");
        }
        if (assessment.isPreviousDirectShipMandatory()) reasons.add("需上一租客直发");
        else if (assessment.isPreviousDirectShipRequired()) reasons.add("建议上一租客直发");
        if (assessment.isNextDirectShipMandatory()) reasons.add("需直发下一租客");
        else if (assessment.isNextDirectShipRequired()) reasons.add("建议直发下一租客");
        return String.join("；", reasons);
    }

    @Data
    public static class Request {
        /** Read-only recommendation: show calendar-feasible options even before physical return verification. */
        private boolean calendarOnly;
        private String pickupMethod;
        private LocalDate startDate;
        private LocalDate endDate;
        private Integer sendEstimateDays;
        private Integer returnEstimateDays;
        private Long excludeOrderId;
        /** 本单去程已实际寄出；编辑时不再重复要求首段寄件预留。 */
        private boolean initialDispatchCompleted;
        /** The edited/current order has already started an ordinary warehouse return. */
        private boolean directSourceOrdinaryReturnStarted;
        /** Real evaluation time used for the 18:00 same-day dispatch cutoff. */
        private LocalDateTime evaluationTime;
        private List<TemporaryOccupancy> temporaryOccupancies = new ArrayList<>();
        /** 已确认但尚未实际执行的 fromOrderId -> toOrderId 直发边。 */
        private java.util.Map<Long, Long> protectedDirectShipEdges = new java.util.HashMap<>();
    }

    @Data
    public static class TemporaryOccupancy {
        private String key;
        private Long equipmentId;
        private LocalDate startDate;
        private LocalDate endDate;
        private Integer sendEstimateDays;
        private Integer returnEstimateDays;
    }

    @Data
    public static class Assessment {
        private Equipment equipment;
        private boolean eligible;
        private String blockedReason;
        private String blockedReasonCode;
        /** 仅供服务层按数据权限拼装冲突说明；计算器本身不泄露订单号。 */
        private RentalOrder blockingOrder;
        private String blockingTemporaryKey;
        private LocalDate blockingStartDate;
        private LocalDate blockingEndDate;
        private RentalOrder previous;
        private RentalOrder next;
        private boolean previousTemporary;
        private boolean nextTemporary;
        private String previousTemporaryKey;
        private String nextTemporaryKey;
        private LocalDate previousTemporaryStartDate;
        private LocalDate previousTemporaryEndDate;
        private LocalDate nextTemporaryStartDate;
        private LocalDate nextTemporaryEndDate;
        private boolean boundedGap;
        private boolean noNextOrder;
        private boolean previousDirectShipRequired;
        private boolean nextDirectShipRequired;
        /** true 表示回仓转寄不可行，保存本单时必须建立对应直发计划。 */
        private boolean previousDirectShipMandatory;
        private boolean nextDirectShipMandatory;
        private int previousTransportDays;
        private int nextTransportDays;
        private int previousRemainingDays;
        private int nextRemainingDays;
        private int totalRemainingDays;
        private int expectedShipmentCount;
        private int previousGapDays = Integer.MAX_VALUE;
        private String reasonText;

        Assessment block(String reason) {
            return block("OTHER", reason);
        }

        Assessment block(String code, String reason) {
            this.eligible = false;
            this.blockedReasonCode = code;
            this.blockedReason = reason;
            return this;
        }

        Assessment blockOverlap(ScheduleBlock block) {
            this.eligible = false;
            this.blockedReasonCode = block.isTemporary() ? "BATCH_RENTAL_OVERLAP" : "RENTAL_OVERLAP";
            this.blockingStartDate = block.getStartDate();
            this.blockingEndDate = block.getEndDate();
            if (block.isTemporary()) {
                this.blockedReason = "与本批次其他已确认订单的租期重叠";
                this.blockingTemporaryKey = block.getTemporaryKey();
            } else {
                this.blockedReason = "与已有排程的租期重叠";
                this.blockingOrder = block.getOrder();
            }
            return this;
        }
    }

    @Data
    private static class Boundary {
        private boolean feasible;
        private boolean directShip;
        private boolean directShipMandatory;
        private int gapDays;
        private int requiredDays;
        private int remainingDays;
        private int shipmentCount;

        static Boundary opening() {
            Boundary value = new Boundary();
            value.feasible = true;
            value.shipmentCount = 1;
            return value;
        }

        static Boundary warehouse(int gap, int required) {
            Boundary value = new Boundary();
            value.feasible = true;
            value.gapDays = gap;
            value.requiredDays = required;
            value.remainingDays = gap - required;
            value.shipmentCount = 2;
            return value;
        }

        static Boundary direct(int gap, int required, boolean mandatory) {
            Boundary value = new Boundary();
            value.feasible = true;
            value.directShip = true;
            value.directShipMandatory = mandatory;
            value.gapDays = gap;
            value.requiredDays = required;
            value.remainingDays = gap - required;
            value.shipmentCount = 1;
            return value;
        }

        static Boundary blocked(int gap, int required) {
            Boundary value = new Boundary();
            value.gapDays = gap;
            value.requiredDays = required;
            return value;
        }
    }

    @Data
    private static class ScheduleBlock {
        private String pickupMethod;
        private RentalOrder order;
        private String temporaryKey;
        private Long orderId;
        private String orderNo;
        private LocalDate startDate;
        private LocalDate endDate;
        private int sendDays;
        private int returnDays;
        private String status;
        private Long directShipToOrderId;

        static ScheduleBlock of(RentalOrder order) {
            ScheduleBlock value = new ScheduleBlock();
            value.order = order;
            value.pickupMethod = order.getPickupMethod();
            value.orderId = order.getId();
            value.orderNo = order.getOrderNo();
            value.startDate = order.getStartDate();
            value.endDate = order.getEndDate();
            value.sendDays = normalizeDays(order.getSendEstimateDays());
            value.returnDays = normalizeDays(order.getReturnEstimateDays());
            value.status = order.getStatus();
            value.directShipToOrderId = order.getDirectShipToOrderId();
            return value;
        }

        static ScheduleBlock of(TemporaryOccupancy temporary) {
            ScheduleBlock value = new ScheduleBlock();
            value.temporaryKey = temporary.getKey();
            value.startDate = temporary.getStartDate();
            value.endDate = temporary.getEndDate();
            value.sendDays = normalizeDays(temporary.getSendEstimateDays());
            value.returnDays = normalizeDays(temporary.getReturnEstimateDays());
            value.status = "TEMPORARY";
            return value;
        }

        boolean isTemporary() {
            return order == null;
        }

        boolean isUnverifiedOverdue(LocalDate today) {
            if (isTemporary() || today == null || endDate == null || !endDate.isBefore(today)) return false;
            // directShipToOrderId 只能在实际直发成功后写入。前单仍保留 RETURNING 等待验机，
            // 但设备已不在前租客手中，不能因此永久阻断后续排程。
            if (directShipToOrderId != null) return false;
            // 已登记普通寄回时，设备仍按回仓运输时效评估；不再把“正在寄回”误当成失联逾期。
            if (DirectShipHandoffPolicy.hasOrdinaryReturnStarted(order)) return false;
            return OrderStatusRules.requiresReturnVerification(status);
        }
    }
}
