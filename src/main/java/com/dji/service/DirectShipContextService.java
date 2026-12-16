package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.common.OrderStatusRules;
import com.dji.common.vo.DirectShipContextVO;
import com.dji.common.vo.DirectShipOrderContextVO;
import com.dji.common.vo.PlannedDirectShipVO;
import com.dji.entity.Equipment;
import com.dji.entity.EquipmentDirectShipPlan;
import com.dji.entity.RentalOrder;
import com.dji.repository.EquipmentDirectShipPlanRepository;
import com.dji.repository.EquipmentRepository;
import com.dji.repository.RentalOrderRepository;
import com.dji.security.DataScope;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** Read-only direct-shipment evidence used by both the ops plan and equipment scan. */
@Service
@RequiredArgsConstructor
public class DirectShipContextService {
    private final RentalOrderRepository orderRepository;
    private final EquipmentRepository equipmentRepository;
    private final EquipmentDirectShipPlanRepository planRepository;
    private final EquipmentScheduleBoardService scheduleBoardService;

    public DirectShipContextVO getContext(Long currentOrderId, Long planId, Integer windowDays, LocalDate anchorDate) {
        RentalOrder current = orderRepository.findById(currentOrderId);
        if (current == null || !DataScope.canViewOrder(current)) {
            throw new IllegalArgumentException("订单不存在或无权查看直发排期");
        }
        DirectShipContextVO result = new DirectShipContextVO();
        result.setCurrentOrder(summary(current, true));
        Equipment equipment = current.getEquipmentId() == null ? null : equipmentRepository.selectById(current.getEquipmentId());
        if (equipment != null) {
            result.setEquipmentId(equipment.getId());
            result.setEquipmentName(equipment.getName());
            result.setEquipmentSn(equipment.getSn());
        }

        EquipmentDirectShipPlan plan = planId == null ? findEffectivePlanForCurrent(current) : planRepository.selectById(planId);
        if (plan == null) {
            result.setExecutable(false);
            result.setBlockedReason("未找到有效绿色直发计划，请按普通寄回和仓库发货处理");
            result.setTimeline(timeline(current, null, windowDays, anchorDate));
            fillNeighbours(result, current);
            return result;
        }
        RentalOrder from = orderRepository.findById(plan.getFromOrderId());
        RentalOrder to = orderRepository.findById(plan.getToOrderId());
        boolean endpointsVisible = from != null && to != null && DataScope.canViewOrder(from) && DataScope.canViewOrder(to);
        if (!endpointsVisible) {
            result.setExecutable(false);
            result.setBlockedReason("直发计划关联订单已变化或不在当前数据范围");
            result.setTimeline(timeline(current, null, windowDays, anchorDate));
            fillNeighbours(result, current);
            return result;
        }
        DirectShipHandoffPolicy.Evaluation evaluation = DirectShipHandoffPolicy.evaluate(plan, from, to);
        boolean hasIntervening = DirectShipHandoffPolicy.hasInterveningOccupancy(from, to, schedulingOrders(plan.getEquipmentId()));
        result.setFromOrder(summary(from, true));
        result.setToOrder(summary(to, true));
        result.setPlan(planSummary(plan, from, to));
        result.setExecutable(evaluation.isValid() && !hasIntervening && (Objects.equals(current.getId(), from.getId())
                || Objects.equals(current.getId(), to.getId())));
        if (!result.isExecutable()) result.setBlockedReason(!evaluation.isValid() ? evaluation.getReason()
                : (hasIntervening ? "设备排期中已插入其他订单，旧直发计划不再有效" : "当前订单不是该直发计划端点"));
        if (evaluation.isValid() && !hasIntervening) {
            LocalDate returnStart = from.getEndDate().plusDays(1);
            LocalDate sendEnd = to.getStartDate().minusDays(1);
            result.setHandoffStartDate(returnStart.isAfter(evaluation.getSendStart()) ? returnStart : evaluation.getSendStart());
            result.setHandoffEndDate(evaluation.getReturnEnd().isBefore(sendEnd) ? evaluation.getReturnEnd() : sendEnd);
        }
        result.setTimeline(timeline(current, result.getHandoffStartDate(), windowDays, anchorDate));
        fillNeighbours(result, current);
        return result;
    }

    private EquipmentDirectShipPlan findEffectivePlanForCurrent(RentalOrder current) {
        if (current == null || current.getId() == null) return null;
        List<EquipmentDirectShipPlan> plans = planRepository.selectList(new LambdaQueryWrapper<EquipmentDirectShipPlan>()
                .eq(EquipmentDirectShipPlan::getDeleteStatus, false)
                .eq(EquipmentDirectShipPlan::getStatus, EquipmentDirectShipPlanService.PLANNED)
                .and(w -> w.eq(EquipmentDirectShipPlan::getFromOrderId, current.getId())
                        .or().eq(EquipmentDirectShipPlan::getToOrderId, current.getId())));
        if (plans == null) return null;
        for (EquipmentDirectShipPlan candidate : plans) {
            RentalOrder from = orderRepository.findById(candidate.getFromOrderId());
            RentalOrder to = orderRepository.findById(candidate.getToOrderId());
            if (DirectShipHandoffPolicy.isGreenPlannedHandoff(candidate, from, to)
                    && !DirectShipHandoffPolicy.hasInterveningOccupancy(from, to, schedulingOrders(candidate.getEquipmentId()))) {
                return candidate;
            }
        }
        return null;
    }

    private List<RentalOrder> schedulingOrders(Long equipmentId) {
        if (equipmentId == null) return new ArrayList<>();
        List<RentalOrder> values = orderRepository.selectList(new LambdaQueryWrapper<RentalOrder>()
                .eq(RentalOrder::getDeleteStatus, false)
                .eq(RentalOrder::getEquipmentId, equipmentId)
                .in(RentalOrder::getStatus, OrderStatusRules.scheduleOccupyingStatuses()));
        return values == null ? new ArrayList<RentalOrder>() : values;
    }

    private List<java.util.Map<String, Object>> timeline(RentalOrder current, LocalDate handoff, Integer days,
                                                          LocalDate anchorDate) {
        if (current.getEquipmentId() == null) return new ArrayList<>();
        int safeDays = days != null && days >= 7 && days <= 30 ? days : 30;
        LocalDate center = anchorDate != null ? anchorDate
                : (handoff != null ? handoff : (current.getStartDate() == null ? LocalDate.now() : current.getStartDate()));
        LocalDate start = center.minusDays((safeDays - 1) / 2);
        return scheduleBoardService.getEquipmentTimeline(current.getEquipmentId(), start, start.plusDays(safeDays - 1));
    }

    private void fillNeighbours(DirectShipContextVO result, RentalOrder current) {
        if (current.getEquipmentId() == null) return;
        List<RentalOrder> all = orderRepository.selectList(new LambdaQueryWrapper<RentalOrder>()
                .eq(RentalOrder::getDeleteStatus, false)
                .eq(RentalOrder::getEquipmentId, current.getEquipmentId())
                .in(RentalOrder::getStatus, OrderStatusRules.scheduleOccupyingStatuses()));
        all.sort(Comparator.comparing(RentalOrder::getStartDate, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(RentalOrder::getEndDate, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(RentalOrder::getId));
        int index = -1;
        for (int i = 0; i < all.size(); i++) if (Objects.equals(current.getId(), all.get(i).getId())) { index = i; break; }
        if (index < 0) return;
        result.setPreviousOrder(index > 0 ? summary(all.get(index - 1), DataScope.canViewOrder(all.get(index - 1))) : null);
        result.setNextOrder(index + 1 < all.size() ? summary(all.get(index + 1), DataScope.canViewOrder(all.get(index + 1))) : null);
    }

    private static PlannedDirectShipVO planSummary(EquipmentDirectShipPlan plan, RentalOrder from, RentalOrder to) {
        PlannedDirectShipVO value = new PlannedDirectShipVO();
        value.setPlanId(plan.getId()); value.setFromOrderId(from.getId()); value.setFromOrderNo(from.getOrderNo());
        value.setFromCustomerName(from.getCustomerName()); value.setToOrderId(to.getId()); value.setToOrderNo(to.getOrderNo());
        value.setToCustomerName(to.getCustomerName()); value.setMinTransportDays(plan.getMinTransportDays());
        return value;
    }

    private static DirectShipOrderContextVO summary(RentalOrder order, boolean visible) {
        if (order == null) return null;
        DirectShipOrderContextVO value = new DirectShipOrderContextVO();
        value.setAnonymous(!visible);
        if (!visible) { value.setStatus("OCCUPIED"); return value; }
        value.setId(order.getId()); value.setOrderNo(order.getOrderNo()); value.setCustomerName(order.getCustomerName());
        value.setCustomerMobile(order.getCustomerMobile()); value.setCustomerAddress(order.getCustomerAddress());
        value.setStatus(order.getStatus()); value.setStartDate(order.getStartDate()); value.setEndDate(order.getEndDate());
        value.setRentalDays(order.getRentalDays() == null && order.getStartDate() != null && order.getEndDate() != null
                ? (int) ChronoUnit.DAYS.between(order.getStartDate(), order.getEndDate()) + 1 : order.getRentalDays());
        value.setSendEstimateDays(order.getSendEstimateDays()); value.setReturnEstimateDays(order.getReturnEstimateDays());
        return value;
    }
}
