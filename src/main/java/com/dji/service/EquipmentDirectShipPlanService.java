package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.dji.common.OrderStatusRules;
import com.dji.common.EquipmentStatusRules;
import com.dji.entity.Equipment;
import com.dji.entity.EquipmentSale;
import com.dji.repository.EquipmentRepository;
import com.dji.repository.EquipmentSaleRepository;
import com.dji.common.dto.EquipmentRecommendationSelectionDTO;
import com.dji.entity.EquipmentDirectShipPlan;
import com.dji.entity.RentalOrder;
import com.dji.repository.EquipmentDirectShipPlanRepository;
import com.dji.repository.RentalOrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class EquipmentDirectShipPlanService {
    public static final String DRAFT = "DRAFT";
    public static final String PLANNED = "PLANNED";
    public static final String EXECUTED = "EXECUTED";
    public static final String INVALID = "INVALID";
    public static final String CANCELLED = "CANCELLED";
    private static final int MIN_FULL_DAYS = 2;

    private final EquipmentDirectShipPlanRepository repository;
    /** Field injection keeps existing isolated service tests on the one-argument constructor. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private RentalOrderRepository rentalOrderRepository;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private EquipmentRepository equipmentRepository;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private EquipmentSaleRepository equipmentSaleRepository;

    private void requireNewPlanAssignable(Long equipmentId) {
        if (equipmentRepository == null) return;
        Equipment equipment = equipmentRepository.findByIdForUpdate(equipmentId);
        if (equipment == null || !EquipmentStatusRules.isAssignable(equipment.getStatus()))
            throw new IllegalArgumentException("该设备已退出新订单库存，保留原直发计划，不新增直发链路");
    }

    static void requirePreSalePlan(Equipment equipment, EquipmentSale sale, EquipmentDirectShipPlan plan) {
        if (equipment == null || !EquipmentStatusRules.isSold(equipment.getStatus())) return;
        if (sale == null || sale.getSoldAt() == null || plan.getCreateTime() == null
                || plan.getCreateTime().isAfter(sale.getSoldAt()))
            throw new IllegalArgumentException("已卖出设备仅可执行卖出前保存的原直发计划");
    }


    @Transactional
    public void replacePlannedEdges(RentalOrder current,
                                    EquipmentRecommendationEvaluator.Assessment assessment) {
        if (current == null || current.getId() == null) {
            throw new IllegalArgumentException("保存直发计划前必须先创建租赁订单");
        }
        requireNewPlanAssignable(current.getEquipmentId());
        invalidateTerminalPlansByEquipment(current.getEquipmentId());
        invalidateRelated(current.getId(), "订单重新采用设备推荐");
        if (assessment == null) return;
        if (!assessment.isEligible()) throw new IllegalArgumentException("当前推荐档期不可用");
        String planStatus = OrderStatusRules.occupiesSchedule(current.getStatus()) ? PLANNED : DRAFT;
        if (assessment.isPreviousDirectShipRequired() && assessment.getPrevious() != null) {
            insertEdge(current.getEquipmentId(), assessment.getPrevious().getId(), current.getId(),
                    assessment.getPreviousTransportDays(), planStatus);
        }
        if (assessment.isNextDirectShipRequired() && assessment.getNext() != null) {
            insertEdge(current.getEquipmentId(), current.getId(), assessment.getNext().getId(),
                    assessment.getNextTransportDays(), planStatus);
        }
    }

    /**
     * Group optimizations are validated as one final graph. Persist their canonical selections
     * without re-running an intermediate one-order schedule that is expected to conflict.
     */
    @Transactional
    public List<EquipmentDirectShipPlan> replacePlannedEdgesFromSelection(RentalOrder current,
                                                 EquipmentRecommendationSelectionDTO selection) {
        if (current == null || current.getId() == null || selection == null
                || !Objects.equals(current.getEquipmentId(), selection.getEquipmentId())) {
            throw new IllegalArgumentException("双单互换直发选择与订单设备不一致");
        }
        requireNewPlanAssignable(current.getEquipmentId());
        invalidateTerminalPlansByEquipment(current.getEquipmentId());
        invalidateRelated(current.getId(), "订单采用双单互换推荐");
        String planStatus = OrderStatusRules.occupiesSchedule(current.getStatus()) ? PLANNED : DRAFT;
        List<EquipmentDirectShipPlan> created = new java.util.ArrayList<>();
        if (Boolean.TRUE.equals(selection.getPreviousDirectShip())) {
            created.add(insertEdge(current.getEquipmentId(), selection.getPreviousOrderId(), current.getId(),
                    normalize(selection.getPreviousTransportDays()), planStatus));
        }
        if (Boolean.TRUE.equals(selection.getNextDirectShip())) {
            created.add(insertEdge(current.getEquipmentId(), current.getId(), selection.getNextOrderId(),
                    normalize(selection.getNextTransportDays()), planStatus));
        }
        return created;
    }

    /** Caller has locked and verified each row against the applying swap's audit. */
    @Transactional
    public void invalidateSwapPlans(java.util.Set<Long> planIds) {
        for (Long id : new java.util.TreeSet<>(planIds)) {
            int updated = repository.update(null, new LambdaUpdateWrapper<EquipmentDirectShipPlan>()
                    .eq(EquipmentDirectShipPlan::getId, id).eq(EquipmentDirectShipPlan::getDeleteStatus, false)
                    .eq(EquipmentDirectShipPlan::getStatus, PLANNED).isNull(EquipmentDirectShipPlan::getActualizedAt)
                    .set(EquipmentDirectShipPlan::getStatus, INVALID)
                    .set(EquipmentDirectShipPlan::getInvalidReason, "双单互换整组回滚"));
            if (updated != 1) throw new IllegalArgumentException("直发计划已变化，整组回滚终止");
        }
    }

    @Transactional
    public void invalidateTerminalPlansByEquipment(Long equipmentId) {
        if (equipmentId != null) repository.invalidateTerminalPlansByEquipment(equipmentId);
    }

    @Transactional
    public void invalidateRelated(Long orderId, String reason) {
        if (orderId == null) return;
        List<EquipmentDirectShipPlan> plans = repository.findOpenRelatedForUpdate(orderId);
        if (plans == null) plans = Collections.emptyList();
        for (EquipmentDirectShipPlan plan : plans) {
            repository.update(null, new LambdaUpdateWrapper<EquipmentDirectShipPlan>()
                    .eq(EquipmentDirectShipPlan::getId, plan.getId())
                    .in(EquipmentDirectShipPlan::getStatus, PLANNED, DRAFT)
                    .set(EquipmentDirectShipPlan::getStatus, INVALID)
                    .set(EquipmentDirectShipPlan::getInvalidReason, reason));
        }
    }

    public boolean hasPlannedRelated(Long orderId) {
        if (orderId == null) return false;
        java.util.List<EquipmentDirectShipPlan> plans = repository.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<EquipmentDirectShipPlan>()
                        .eq(EquipmentDirectShipPlan::getDeleteStatus, false)
                        .eq(EquipmentDirectShipPlan::getStatus, PLANNED)
                        .and(w -> w.eq(EquipmentDirectShipPlan::getFromOrderId, orderId)
                                .or().eq(EquipmentDirectShipPlan::getToOrderId, orderId)));
        if (plans == null) return false;
        for (EquipmentDirectShipPlan plan : plans) if (isEffective(plan)) return true;
        return false;
    }

    /**
     * Rebuild the operator-approved selection persisted while a pending order was edited.
     * The separate status endpoint does not carry the edit form's transient selection DTO;
     * use only locked, still-open graph edges and let the recommendation evaluator re-check
     * the exact current neighbors and transport window before confirming.
     */
    @Transactional
    public EquipmentRecommendationSelectionDTO findSavedSelectionForUpdate(RentalOrder current) {
        if (current == null || current.getId() == null || current.getEquipmentId() == null) return null;
        List<EquipmentDirectShipPlan> plans = repository.findOpenRelatedForUpdate(current.getId());
        if (plans == null || plans.isEmpty()) return null;

        EquipmentRecommendationSelectionDTO selection = null;
        for (EquipmentDirectShipPlan plan : plans) {
            if (plan == null || Boolean.TRUE.equals(plan.getDeleteStatus())
                    || !(DRAFT.equals(plan.getStatus()) || PLANNED.equals(plan.getStatus()))) continue;
            boolean incoming = Objects.equals(plan.getToOrderId(), current.getId());
            boolean outgoing = Objects.equals(plan.getFromOrderId(), current.getId());
            if (!incoming && !outgoing) continue;
            if (incoming && outgoing || !Objects.equals(plan.getEquipmentId(), current.getEquipmentId())
                    || plan.getFromOrderId() == null || plan.getToOrderId() == null
                    || plan.getActualizedAt() != null) {
                throw new IllegalArgumentException("已保存的直发计划与当前订单不一致，请重新编辑并采用推荐");
            }
            if (selection == null) {
                selection = new EquipmentRecommendationSelectionDTO();
                selection.setEquipmentId(current.getEquipmentId());
                selection.setPreviousDirectShip(false);
                selection.setNextDirectShip(false);
            }
            if (incoming) {
                if (selection.getPreviousOrderId() != null) {
                    throw new IllegalArgumentException("已保存的上一单直发计划不唯一，请重新编辑并采用推荐");
                }
                selection.setPreviousOrderId(plan.getFromOrderId());
                selection.setPreviousDirectShip(true);
                selection.setPreviousTransportDays(normalize(plan.getMinTransportDays()));
            } else {
                if (selection.getNextOrderId() != null) {
                    throw new IllegalArgumentException("已保存的下一单直发计划不唯一，请重新编辑并采用推荐");
                }
                selection.setNextOrderId(plan.getToOrderId());
                selection.setNextDirectShip(true);
                selection.setNextTransportDays(normalize(plan.getMinTransportDays()));
            }
        }
        return selection;
    }

    @Transactional
    public EquipmentDirectShipPlan findPlannedOutgoingForUpdate(Long orderId) {
        EquipmentDirectShipPlan plan = orderId == null ? null : repository.findPlannedFromForUpdate(orderId);
        return isEffective(plan) ? plan : null;
    }

    @Transactional
    public EquipmentDirectShipPlan findPlannedIncomingForUpdate(Long orderId) {
        EquipmentDirectShipPlan plan = orderId == null ? null : repository.findPlannedToForUpdate(orderId);
        return isEffective(plan) ? plan : null;
    }

    private boolean isEffective(EquipmentDirectShipPlan plan) {
        if (plan == null || rentalOrderRepository == null) return plan != null;
        RentalOrder from = rentalOrderRepository.findById(plan.getFromOrderId());
        RentalOrder to = rentalOrderRepository.findById(plan.getToOrderId());
        if (!DirectShipHandoffPolicy.isGreenPlannedHandoff(plan, from, to)) return false;
        return !DirectShipHandoffPolicy.hasInterveningOccupancy(from, to, schedulingOrders(plan.getEquipmentId()));
    }

    private List<RentalOrder> schedulingOrders(Long equipmentId) {
        if (equipmentId == null || rentalOrderRepository == null) return Collections.emptyList();
        List<RentalOrder> orders = rentalOrderRepository.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<RentalOrder>()
                        .eq(RentalOrder::getDeleteStatus, false)
                        .eq(RentalOrder::getEquipmentId, equipmentId)
                        .in(RentalOrder::getStatus, OrderStatusRules.scheduleOccupyingStatuses()));
        return orders == null ? Collections.<RentalOrder>emptyList() : orders;
    }

    /** 锁定并校验前端所指向的唯一计划，避免仅凭相邻关系或过期页面执行直发。 */
    @Transactional
    public EquipmentDirectShipPlan requirePlannedEdgeForUpdate(Long planId, RentalOrder current, RentalOrder next) {
        if (planId == null) throw new IllegalArgumentException("直发计划已失效，请刷新运营计划");
        EquipmentDirectShipPlan plan = repository.findByIdForUpdate(planId);
        if (plan == null || !PLANNED.equals(plan.getStatus()) || Boolean.TRUE.equals(plan.getDeleteStatus())) {
            throw new IllegalArgumentException("直发计划已失效或已执行，请刷新运营计划");
        }
        if (current == null || next == null
                || !Objects.equals(plan.getFromOrderId(), current.getId())
                || !Objects.equals(plan.getToOrderId(), next.getId())
                || !Objects.equals(plan.getEquipmentId(), current.getEquipmentId())
                || !Objects.equals(plan.getEquipmentId(), next.getEquipmentId())) {
            throw new IllegalArgumentException("直发计划与订单或设备不一致，请刷新后重试");
        }
        if (equipmentRepository != null) {
            Equipment equipment = equipmentRepository.selectById(plan.getEquipmentId());
            if (equipment != null && EquipmentStatusRules.isSold(equipment.getStatus())) {
                EquipmentSale sale = equipmentSaleRepository == null ? null
                        : equipmentSaleRepository.findByEquipmentIdForUpdate(plan.getEquipmentId());
                requirePreSalePlan(equipment, sale, plan);
            }
        }
        DirectShipHandoffPolicy.Evaluation handoff = DirectShipHandoffPolicy.evaluate(plan, current, next);
        if (!handoff.isValid()) {
            throw new IllegalArgumentException("直发计划不是当前绿色交接：" + handoff.getReason());
        }
        if (rentalOrderRepository != null && DirectShipHandoffPolicy.hasInterveningOccupancy(current, next,
                rentalOrderRepository.findSchedulingOrdersForUpdate(plan.getEquipmentId()))) {
            throw new IllegalArgumentException("直发计划不再是当前绿色交接：设备排期中已插入其他订单");
        }
        return plan;
    }

    @Transactional
    public boolean isExecutedEdgeForUpdate(Long planId, RentalOrder current, RentalOrder next) {
        return isExecutedEdgeForUpdate(planId, current, next, null, null);
    }

    /** 已执行直发的幂等重试必须携带与首次执行完全一致的发出/到达日期。 */
    @Transactional
    public boolean isExecutedEdgeForUpdate(Long planId, RentalOrder current, RentalOrder next,
                                           LocalDate actualShipDate, LocalDate expectedDeliveryDate) {
        if (planId == null || current == null || next == null) return false;
        EquipmentDirectShipPlan plan = repository.findByIdForUpdate(planId);
        boolean sameEdge = plan != null && EXECUTED.equals(plan.getStatus())
                && !Boolean.TRUE.equals(plan.getDeleteStatus())
                && Objects.equals(plan.getFromOrderId(), current.getId())
                && Objects.equals(plan.getToOrderId(), next.getId())
                && Objects.equals(plan.getEquipmentId(), current.getEquipmentId())
                && Objects.equals(plan.getEquipmentId(), next.getEquipmentId());
        if (!sameEdge) return false;
        return actualShipDate == null && expectedDeliveryDate == null
                || Objects.equals(plan.getActualShipDate(), actualShipDate)
                && Objects.equals(plan.getExpectedDeliveryDate(), expectedDeliveryDate);
    }

    /**
     * 实际直发前复核同设备、计划对象以及实际发货日后的完整运输日。
     * 历史单无计划时允许人工直发，但仍不能以旧排程日期绕过当天的时效约束。
     */
    @Transactional
    public EquipmentDirectShipPlan validateActualDirectShip(RentalOrder current, RentalOrder next) {
        return validateActualDirectShip(current, next,
                next == null ? null : next.getSendEstimateDays(), LocalDate.now());
    }

    @Transactional
    public EquipmentDirectShipPlan validateActualDirectShip(RentalOrder current, RentalOrder next,
                                                             Integer effectiveNextSendDays,
                                                             LocalDate actualShipDate) {
        LocalDate businessToday = LocalDate.now(DirectShipHandoffPolicy.BUSINESS_ZONE);
        LocalDateTime actualShipAt = actualShipDate != null && actualShipDate.equals(businessToday)
                ? LocalDateTime.now(DirectShipHandoffPolicy.BUSINESS_ZONE)
                : (actualShipDate == null ? LocalDateTime.now(DirectShipHandoffPolicy.BUSINESS_ZONE)
                : actualShipDate.atStartOfDay());
        return validateActualDirectShip(current, next, effectiveNextSendDays, actualShipAt);
    }

    /** Same validation with a precise dispatch moment for the 18:00 cutoff. */
    @Transactional
    public EquipmentDirectShipPlan validateActualDirectShip(RentalOrder current, RentalOrder next,
                                                             Integer effectiveNextSendDays,
                                                             LocalDateTime actualShipAt) {
        if (current == null || next == null || !Objects.equals(current.getEquipmentId(), next.getEquipmentId())) {
            throw new IllegalArgumentException("下一单不是同一台设备，无法直发");
        }
        if (current.getEndDate() == null || next.getStartDate() == null) {
            throw new IllegalArgumentException("直发订单租期不完整");
        }
        if (actualShipAt == null) actualShipAt = LocalDateTime.now(DirectShipHandoffPolicy.BUSINESS_ZONE);
        LocalDate actualShipDate = actualShipAt.toLocalDate();
        if (DirectShipHandoffPolicy.hasOrdinaryReturnStarted(current)) {
            throw new IllegalArgumentException("上一单已登记普通寄回，不能再执行直发");
        }
        EquipmentDirectShipPlan from = repository.findPlannedFromForUpdate(current.getId());
        EquipmentDirectShipPlan to = repository.findPlannedToForUpdate(next.getId());
        if (from != null && !Objects.equals(from.getToOrderId(), next.getId())) {
            throw new IllegalArgumentException("本单已有其他直发计划对象，请按计划处理或先重新排程");
        }
        if (to != null && !Objects.equals(to.getFromOrderId(), current.getId())) {
            throw new IllegalArgumentException("下一单已有其他直发计划对象，请先重新排程");
        }
        EquipmentDirectShipPlan plan = from != null ? from : to;
        int required = Math.max(MIN_FULL_DAYS, Math.max(normalize(current.getReturnEstimateDays()),
                normalize(effectiveNextSendDays)));
        if (plan != null && plan.getMinTransportDays() != null) {
            required = Math.max(required, plan.getMinTransportDays());
        }
        int scheduledFullDays = fullDaysBetween(current.getEndDate(), next.getStartDate());
        if (scheduledFullDays < required) {
            throw new IllegalArgumentException("直发至少需要两整天运输预留；计划仅 "
                    + Math.max(0, scheduledFullDays) + " 天");
        }
        int actualFullDays = DirectShipHandoffPolicy.availableTransitDays(actualShipDate, next.getStartDate(), actualShipAt);
        if (actualFullDays < required) {
            throw new IllegalArgumentException("实际发货后到下一单起租仅剩 "
                    + Math.max(0, actualFullDays) + " 整天，不满足直发运输预留");
        }
        return plan;
    }

    /**
     * 实际录入直发单号时，运营可凭已取得的物流信息确认到达日期。
     * 这只替代执行时的运输窗口复核；排机推荐和已保存计划仍按保守时效生成。
     */
    @Transactional
    public int validateActualDirectShipWithExpectedDelivery(RentalOrder current, RentalOrder next,
                                                             LocalDate expectedDeliveryDate,
                                                             LocalDateTime actualShipAt) {
        validateActualDirectShipPair(current, next, actualShipAt);
        if (expectedDeliveryDate == null) {
            throw new IllegalArgumentException("请确认预计送达日期");
        }
        LocalDate actualShipDate = actualShipAt.toLocalDate();
        LocalDate businessToday = LocalDate.now(DirectShipHandoffPolicy.BUSINESS_ZONE);
        if (actualShipDate.isAfter(businessToday)) {
            throw new IllegalArgumentException("实际发出日期不能晚于今天");
        }
        if (actualShipDate.isBefore(current.getEndDate())) {
            throw new IllegalArgumentException("实际发出日期不能早于上一单租期结束日");
        }
        if (!actualShipDate.isBefore(next.getStartDate())) {
            throw new IllegalArgumentException("实际发出日期必须早于下一单起租日");
        }
        if (expectedDeliveryDate.isBefore(actualShipDate)) {
            throw new IllegalArgumentException("预计送达日期不能早于实际发出日");
        }
        if (!expectedDeliveryDate.isBefore(next.getStartDate())) {
            throw new IllegalArgumentException("预计送达日期必须早于下一单起租日");
        }
        return (int) ChronoUnit.DAYS.between(actualShipDate, expectedDeliveryDate);
    }

    private void validateActualDirectShipPair(RentalOrder current, RentalOrder next, LocalDateTime actualShipAt) {
        if (current == null || next == null || !Objects.equals(current.getEquipmentId(), next.getEquipmentId())) {
            throw new IllegalArgumentException("下一单不是同一台设备，无法直发");
        }
        if (current.getEndDate() == null || next.getStartDate() == null) {
            throw new IllegalArgumentException("直发订单租期不完整");
        }
        if (actualShipAt == null) {
            throw new IllegalArgumentException("实际发出时间不能为空");
        }
        if (DirectShipHandoffPolicy.hasOrdinaryReturnStarted(current)) {
            throw new IllegalArgumentException("上一单已登记普通寄回，不能再执行直发");
        }
    }

    private static int fullDaysBetween(LocalDate fromDate, LocalDate toDate) {
        return (int) ChronoUnit.DAYS.between(fromDate, toDate) - 1;
    }

    @Transactional
    public void markExecuted(EquipmentDirectShipPlan plan) {
        markExecuted(plan, null);
    }

    @Transactional
    public void markExecuted(EquipmentDirectShipPlan plan, LocalDate expectedDeliveryDate) {
        markExecuted(plan, null, expectedDeliveryDate);
    }

    @Transactional
    public void markExecuted(EquipmentDirectShipPlan plan, LocalDate actualShipDate, LocalDate expectedDeliveryDate) {
        if (plan == null || plan.getId() == null) return;
        repository.update(null, new LambdaUpdateWrapper<EquipmentDirectShipPlan>()
                .eq(EquipmentDirectShipPlan::getId, plan.getId())
                .eq(EquipmentDirectShipPlan::getStatus, PLANNED)
                .set(EquipmentDirectShipPlan::getStatus, EXECUTED)
                .set(EquipmentDirectShipPlan::getActualizedAt, LocalDateTime.now())
                .set(actualShipDate != null, EquipmentDirectShipPlan::getActualShipDate, actualShipDate)
                .set(expectedDeliveryDate != null, EquipmentDirectShipPlan::getExpectedDeliveryDate, expectedDeliveryDate));
    }

    private EquipmentDirectShipPlan insertEdge(Long equipmentId, Long fromOrderId, Long toOrderId, int transportDays, String status) {
        if (fromOrderId == null || toOrderId == null || fromOrderId.equals(toOrderId)) {
            throw new IllegalArgumentException("直发计划前后订单无效");
        }
        EquipmentDirectShipPlan value = new EquipmentDirectShipPlan();
        value.setEquipmentId(equipmentId);
        value.setFromOrderId(fromOrderId);
        value.setToOrderId(toOrderId);
        value.setMinTransportDays(Math.max(MIN_FULL_DAYS, transportDays));
        value.setStatus(status);
        value.setDeleteStatus(false);
        try {
            repository.insert(value);
        } catch (DataIntegrityViolationException error) {
            throw new IllegalArgumentException("相邻订单已有其他有效直发计划，请刷新后重新排程");
        }
        return value;
    }

    private static int normalize(Integer value) {
        return value == null ? 1 : Math.max(0, value);
    }
}
