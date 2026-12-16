package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.common.OrderStatusRules;
import com.dji.common.EquipmentStatusRules;
import com.dji.common.dto.EquipmentRecommendationRequest;
import com.dji.common.dto.EquipmentRecommendationSelectionDTO;
import com.dji.common.vo.EquipmentRecommendationVO;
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
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class EquipmentRecommendationService {
    private final EquipmentRepository equipmentRepository;
    private final RentalOrderRepository rentalOrderRepository;
    private final EquipmentDirectShipPlanRepository directShipPlanRepository;
    private final EquipmentRecommendationEvaluator evaluator;

    public EquipmentRecommendationVO recommend(EquipmentRecommendationRequest request) {
        validateRequest(request);
        requireAccessibleEditedOrder(request.getExcludeOrderId());
        return recommend(request, loadSnapshot(request.getCategoryId()));
    }

    /** One category load, shared across all scan orders; no candidate-level repository calls. */
    public CategorySnapshot loadSnapshot(Long categoryId) {
        if (categoryId == null) throw new IllegalArgumentException("请选择设备分类");
        List<Equipment> equipment = equipmentRepository.selectList(new LambdaQueryWrapper<Equipment>()
                .eq(Equipment::getDeleteStatus, false)
                .eq(Equipment::getCategoryId, categoryId)
                .ne(Equipment::getStatus, "MAINTENANCE")
                .ne(Equipment::getStatus, "BROKEN")
                .ne(Equipment::getStatus, "DISABLED")
                .ne(Equipment::getStatus, "SOLD")
                .orderByAsc(Equipment::getId));
        // 查询条件是生产快速路径；保留服务层防线，防止 mock、适配器或未来查询变更泄漏停用设备。
        equipment = equipment.stream()
                .filter(item -> item != null && EquipmentStatusRules.isAssignable(item.getStatus()))
                .collect(Collectors.toList());
        if (equipment.isEmpty()) return new CategorySnapshot(categoryId, equipment,
                Collections.emptyList(), Collections.emptyList(), LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")));
        List<Long> equipmentIds = equipment.stream().map(Equipment::getId).collect(Collectors.toList());
        List<RentalOrder> orders = rentalOrderRepository.selectList(new LambdaQueryWrapper<RentalOrder>()
                .in(RentalOrder::getEquipmentId, equipmentIds)
                .eq(RentalOrder::getDeleteStatus, false)
                // 已完结的普通订单不占档；仅保留仍挂着实际直发目标的记录以保护已执行交接链。
                .and(w -> w.notIn(RentalOrder::getStatus, "CANCELLED", "COMPLETED")
                        .or().isNotNull(RentalOrder::getDirectShipToOrderId))
                .orderByAsc(RentalOrder::getStartDate)
                .orderByAsc(RentalOrder::getId));
        return new CategorySnapshot(categoryId, equipment, orders,
                directShipPlanRepository.findPlannedByEquipmentIds(equipmentIds), LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")));
    }

    public EquipmentRecommendationVO recommend(EquipmentRecommendationRequest request, CategorySnapshot snapshot) {
        validateRequest(request);
        if (snapshot == null || !Objects.equals(request.getCategoryId(), snapshot.getCategoryId()))
            throw new IllegalArgumentException("推荐分类快照不匹配");
        List<Equipment> equipment = snapshot.getEquipment();
        List<RentalOrder> orders = snapshot.getOrders();
        Map<Long, List<RentalOrder>> byEquipment = orders.stream()
                .filter(o -> o.getEquipmentId() != null)
                .collect(Collectors.groupingBy(RentalOrder::getEquipmentId));

        EquipmentRecommendationEvaluator.Request evaluationRequest = toEvaluationRequest(request);
        RentalOrder edited = orders.stream().filter(o -> Objects.equals(o.getId(), request.getExcludeOrderId()))
                .findFirst().orElse(null);
        applyProtectedEdges(evaluationRequest, snapshot.getPlans());
        evaluationRequest.setDirectSourceOrdinaryReturnStarted(
                edited != null && DirectShipHandoffPolicy.hasOrdinaryReturnStarted(edited));
        boolean sourceRemovalFeasible = edited == null || isSourceRemovalFeasible(snapshot, request);
        List<EquipmentRecommendationEvaluator.Assessment> assessments = new ArrayList<>();
        for (Equipment item : equipment) {
            boolean sameEquipment = edited != null && Objects.equals(edited.getEquipmentId(), item.getId());
            evaluationRequest.setInitialDispatchCompleted(sameEquipment && initialDispatchCompleted(edited));
            if (request.getPickupMethod() == null && edited != null) evaluationRequest.setPickupMethod(edited.getPickupMethod());
            EquipmentRecommendationEvaluator.Assessment assessment = evaluator.evaluate(item,
                    byEquipment.getOrDefault(item.getId(), Collections.emptyList()), evaluationRequest, snapshot.getToday());
            if (edited != null && !sameEquipment && !sourceRemovalFeasible)
                assessment.block("移出本单将破坏原设备排程或受保护直发链路");
            assessments.add(assessment);
        }
        ScheduleConsolidationScorer scorer = new ScheduleConsolidationScorer();
        EquipmentRecommendationEvaluator.Assessment current = edited == null ? null : assessments.stream()
                .filter(a -> Objects.equals(a.getEquipment().getId(), edited.getEquipmentId())).findFirst().orElse(null);
        EquipmentRecommendationVO.ConsolidationMetrics before = scorer.score(snapshot, request,
                edited == null ? null : edited.getEquipmentId(), current);
        Map<Long, EquipmentRecommendationVO.ConsolidationMetrics> scores = new HashMap<>();
        for (EquipmentRecommendationEvaluator.Assessment a : assessments)
            if (a.isEligible()) scores.put(a.getEquipment().getId(), scorer.score(snapshot, request, a.getEquipment().getId(), a));
        List<EquipmentRecommendationEvaluator.Assessment> ranked = assessments.stream()
                .filter(EquipmentRecommendationEvaluator.Assessment::isEligible)
                .sorted((x,y) -> {
                    int comparison = ScheduleConsolidationScorer.compare(scores.get(x.getEquipment().getId()), scores.get(y.getEquipment().getId()));
                    if (comparison != 0) return comparison;
                    // Preserve the original assignment on a business tie; IDs only break remaining ties.
                    if (edited != null) {
                        boolean xOriginal = Objects.equals(x.getEquipment().getId(),edited.getEquipmentId());
                        boolean yOriginal = Objects.equals(y.getEquipment().getId(),edited.getEquipmentId());
                        if (xOriginal != yOriginal) return xOriginal ? -1 : 1;
                    }
                    return x.getEquipment().getId().compareTo(y.getEquipment().getId());
                }).collect(Collectors.toList());
        EquipmentRecommendationVO response = new EquipmentRecommendationVO();
        response.setAlgorithmVersion(ScheduleConsolidationScorer.ALGORITHM_VERSION);
        response.setEvaluationStart(snapshot.getToday());
        response.setEvaluationEnd(scorer.evaluationEnd(snapshot, request));
        response.setBasisHash(basisHash(snapshot, request));
        int rank = 1;
        for (EquipmentRecommendationEvaluator.Assessment assessment : ranked) {
            EquipmentRecommendationVO.Candidate candidate = toCandidate(assessment, rank, rank == 1);
            EquipmentRecommendationVO.ConsolidationMetrics after = scores.get(candidate.getEquipmentId());
            EquipmentRecommendationVO.ConsolidationBenefit benefit = new EquipmentRecommendationVO.ConsolidationBenefit();
            benefit.setBefore(before); benefit.setAfter(after);
            benefit.setStrictImprovement(ScheduleConsolidationScorer.compare(after, before) < 0);
            benefit.setEntireDeviceFreed(after.getOccupiedDeviceCount() < before.getOccupiedDeviceCount());
            benefit.setLongestIdleBefore(before.getLongestIdleDays()); benefit.setLongestIdleAfter(after.getLongestIdleDays());
            candidate.setConsolidationBenefit(benefit);
            response.getCandidates().add(candidate);
            rank++;
        }
        for (EquipmentRecommendationEvaluator.Assessment assessment : assessments) {
            if (!assessment.isEligible()) response.getUnavailable().add(toCandidate(assessment, 0, false));
        }
        if (!response.getCandidates().isEmpty()) {
            response.setBestEquipmentId(response.getCandidates().get(0).getEquipmentId());
            response.setMessage("已按当前已知订单和物流时效生成推荐方案");
        } else {
            response.setMessage(firstBlockedReason(response.getUnavailable()));
        }
        return response;
    }

    /** Feasibility-only path for round compatibility; reuses exactly the existing evaluator and source guard. */
    public EquipmentRecommendationVO.Candidate feasibleCandidate(EquipmentRecommendationRequest request,
            CategorySnapshot snapshot, Long targetEquipmentId) {
        EquipmentRecommendationEvaluator.Assessment assessment = feasibleAssessment(request, snapshot, targetEquipmentId);
        return assessment == null ? null : toCandidate(assessment, 0, false);
    }

    /** Internal optimizer guard: a necessary handoff is not an optional efficiency suggestion. */
    boolean requiresDirectShipment(EquipmentRecommendationRequest request, CategorySnapshot snapshot, Long targetEquipmentId) {
        EquipmentRecommendationEvaluator.Assessment assessment = feasibleAssessment(request, snapshot, targetEquipmentId);
        return assessment != null && (assessment.isPreviousDirectShipMandatory() || assessment.isNextDirectShipMandatory());
    }

    private EquipmentRecommendationEvaluator.Assessment feasibleAssessment(EquipmentRecommendationRequest request,
            CategorySnapshot snapshot, Long targetEquipmentId) {
        Equipment target = snapshot.getEquipment().stream().filter(e -> Objects.equals(e.getId(), targetEquipmentId))
                .findFirst().orElse(null);
        if (target == null) return null;
        RentalOrder edited = snapshot.getOrders().stream().filter(o -> Objects.equals(o.getId(), request.getExcludeOrderId()))
                .findFirst().orElse(null);
        boolean sameEquipment = edited != null && Objects.equals(edited.getEquipmentId(), targetEquipmentId);
        if (edited != null && !sameEquipment && !isSourceRemovalFeasible(snapshot, request)) return null;
        EquipmentRecommendationEvaluator.Request evaluation = toEvaluationRequest(request);
        if (request.getPickupMethod() == null && edited != null) evaluation.setPickupMethod(edited.getPickupMethod());
        evaluation.setInitialDispatchCompleted(sameEquipment && initialDispatchCompleted(edited));
        evaluation.setDirectSourceOrdinaryReturnStarted(
                edited != null && DirectShipHandoffPolicy.hasOrdinaryReturnStarted(edited));
        applyProtectedEdges(evaluation, snapshot.getPlans());
        EquipmentRecommendationEvaluator.Assessment assessment = evaluator.evaluate(target,
                snapshot.getOrders().stream().filter(o -> Objects.equals(o.getEquipmentId(), targetEquipmentId))
                        .collect(Collectors.toList()), evaluation, snapshot.getToday());
        return assessment.isEligible() ? assessment : null;
    }

    @lombok.Getter
    public static class CategorySnapshot {
        private final Long categoryId;
        private final List<Equipment> equipment;
        private final List<RentalOrder> orders;
        private final List<EquipmentDirectShipPlan> plans;
        private final LocalDate today;
        public CategorySnapshot(Long categoryId, List<Equipment> equipment, List<RentalOrder> orders,
                                List<EquipmentDirectShipPlan> plans, LocalDate today) {
            this.categoryId = categoryId;
            this.equipment = Collections.unmodifiableList(equipment.stream().filter(Objects::nonNull)
                    .filter(e -> !Boolean.TRUE.equals(e.getDeleteStatus()) && EquipmentStatusRules.isAssignable(e.getStatus()))
                    .sorted(java.util.Comparator.comparing(Equipment::getId)).collect(Collectors.toList()));
            this.orders = Collections.unmodifiableList((orders == null ? Collections.<RentalOrder>emptyList() : orders)
                    .stream().filter(Objects::nonNull)
                    .sorted(java.util.Comparator.comparing(RentalOrder::getStartDate,java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder()))
                            .thenComparing(RentalOrder::getId,java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())))
                    .collect(Collectors.toList()));
            this.plans = Collections.unmodifiableList(new ArrayList<>(plans == null ? Collections.emptyList() : plans));
            this.today = today == null ? LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")) : today;
        }
    }

    /** Removing an order must leave the source feasible without silently creating a new direct edge. */
    public boolean isSourceRemovalFeasible(CategorySnapshot snapshot, EquipmentRecommendationRequest request) {
        if (request.getExcludeOrderId() == null) return true;
        RentalOrder edited = snapshot.getOrders().stream().filter(o -> Objects.equals(o.getId(),request.getExcludeOrderId()))
                .findFirst().orElse(null);
        if (edited == null) return false;
        for (EquipmentDirectShipPlan p : snapshot.getPlans())
            if (Objects.equals(p.getFromOrderId(),edited.getId()) || Objects.equals(p.getToOrderId(),edited.getId())) return false;
        for (RentalOrder o : snapshot.getOrders())
            if ((Objects.equals(o.getId(),edited.getId()) && o.getDirectShipToOrderId()!=null)
                    || Objects.equals(o.getDirectShipToOrderId(),edited.getId())) return false;
        if (initialDispatchCompleted(edited)) return false;
        Equipment equipment = snapshot.getEquipment().stream().filter(e -> Objects.equals(e.getId(),edited.getEquipmentId()))
                .findFirst().orElse(null);
        if (equipment == null) return false;
        List<RentalOrder> remaining = snapshot.getOrders().stream()
                .filter(ScheduleConsolidationScorer::active)
                .filter(o -> Objects.equals(o.getEquipmentId(),edited.getEquipmentId()) && !Objects.equals(o.getId(),edited.getId()))
                .collect(Collectors.toList());
        // Temporaries participate in the newly adjacent source boundary too.
        long temporaryId = -1;
        if (request.getTemporaryOccupancies() != null) {
            for (EquipmentRecommendationRequest.TemporaryOccupancyDTO t : request.getTemporaryOccupancies()) {
                if (t == null || !OrderStatusRules.occupiesSchedule(t.getStatus())
                        || !Objects.equals(t.getEquipmentId(),edited.getEquipmentId())
                        || t.getStartDate()==null || t.getEndDate()==null) continue;
                RentalOrder temp = new RentalOrder();temp.setId(temporaryId--);temp.setEquipmentId(t.getEquipmentId());
                temp.setStartDate(t.getStartDate());temp.setEndDate(t.getEndDate());temp.setSendEstimateDays(t.getSendEstimateDays());
                temp.setReturnEstimateDays(t.getReturnEstimateDays());temp.setStatus("TEMPORARY");remaining.add(temp);
            }
        }
        RentalOrder next = remaining.stream().filter(o -> o.getStartDate().isAfter(edited.getEndDate()))
                .min(java.util.Comparator.comparing(RentalOrder::getStartDate)).orElse(null);
        if (next == null) return true;
        RentalOrder previous = remaining.stream().filter(o -> o.getEndDate().isBefore(edited.getStartDate()))
                .max(java.util.Comparator.comparing(RentalOrder::getEndDate)).orElse(null);
        EquipmentRecommendationEvaluator.Request check = new EquipmentRecommendationEvaluator.Request();
        check.setCalendarOnly(true);
        check.setStartDate(next.getStartDate());check.setEndDate(next.getEndDate());check.setExcludeOrderId(next.getId());
        check.setPickupMethod(next.getPickupMethod());check.setSendEstimateDays(next.getSendEstimateDays());
        check.setReturnEstimateDays(next.getReturnEstimateDays());check.setInitialDispatchCompleted(initialDispatchCompleted(next));
        check.setDirectSourceOrdinaryReturnStarted(DirectShipHandoffPolicy.hasOrdinaryReturnStarted(next));
        check.setEvaluationTime(LocalDateTime.now(DirectShipHandoffPolicy.BUSINESS_ZONE));
        // The next order's outgoing edge and later conflicts are unchanged by this removal.
        EquipmentRecommendationEvaluator.Assessment a = evaluator.evaluate(equipment,
                previous == null ? Collections.emptyList() : Collections.singletonList(previous),check,snapshot.getToday());
        boolean fixedEdge = previous != null && (Objects.equals(previous.getDirectShipToOrderId(),next.getId())
                || snapshot.getPlans().stream().anyMatch(p -> p != null && Objects.equals(p.getFromOrderId(),previous.getId())
                && Objects.equals(p.getToOrderId(),next.getId())));
        return a.isEligible() && (!a.isPreviousDirectShipMandatory() || fixedEdge);
    }

    /** Includes full category state, not only nearest neighbours. Request insertion and temporaries also invalidate it. */
    public String basisHash(CategorySnapshot snapshot, EquipmentRecommendationRequest request) {
        try {
            List<String> rows = new ArrayList<>();
            rows.add("version=" + ScheduleConsolidationScorer.ALGORITHM_VERSION + ";today=" + snapshot.getToday());
            rows.add("category=" + snapshot.getCategoryId());
            for (Equipment e : snapshot.getEquipment()) rows.add("E:" + canonical(java.util.Arrays.asList(e.getId(),e.getCategoryId(),e.getStatus(),e.getDeleteStatus())));
            for (RentalOrder o : snapshot.getOrders()) {
                if (!OrderStatusRules.occupiesSchedule(o.getStatus()) && o.getDirectShipToOrderId() == null
                        && !Objects.equals(o.getId(), request.getExcludeOrderId())) continue;
                rows.add("O:" + canonical(java.util.Arrays.asList(o.getId(),o.getEquipmentId(),o.getStartDate(),o.getEndDate(),
                        o.getSendEstimateDays(),o.getReturnEstimateDays(),o.getPickupMethod(),o.getStatus(),o.getDeleteStatus(),
                        o.getSendTime(),o.getReturnTime(),o.getDirectShipToOrderId(),o.getDirectShipAt(),o.getTrackingNoSend(),o.getTrackingNoReturn())));
            }
            for (EquipmentDirectShipPlan p : snapshot.getPlans()) rows.add("P:" + canonical(p));
            rows.add("R:" + canonical(requestForBasis(request)));
            Collections.sort(rows);
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(String.join("\n",rows).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(); for(byte b : digest) hex.append(String.format("%02x",b & 255));
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper BASIS_MAPPER = new com.fasterxml.jackson.databind.ObjectMapper()
            .findAndRegisterModules()
            .configure(com.fasterxml.jackson.databind.MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
            .configure(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

    private static EquipmentRecommendationRequest requestForBasis(EquipmentRecommendationRequest source) {
        EquipmentRecommendationRequest target = new EquipmentRecommendationRequest();
        target.setCategoryId(source.getCategoryId());
        target.setStartDate(source.getStartDate());
        target.setEndDate(source.getEndDate());
        target.setPickupMethod(source.getPickupMethod());
        target.setSendEstimateDays(source.getSendEstimateDays());
        target.setReturnEstimateDays(source.getReturnEstimateDays());
        target.setExcludeOrderId(source.getExcludeOrderId());
        target.setTemporaryOccupancies(source.getTemporaryOccupancies() == null
                ? Collections.emptyList()
                : source.getTemporaryOccupancies().stream()
                .filter(Objects::nonNull)
                .filter(item -> OrderStatusRules.occupiesSchedule(item.getStatus()))
                .collect(Collectors.toList()));
        return target;
    }

    private static String canonical(Object value) {
        try { return BASIS_MAPPER.writeValueAsString(value); }
        catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalStateException(e); }
    }

    /**
     * 保存前复核客户端采用的推荐结果。调用方须先锁定设备行，再调用本方法。
     */
    public EquipmentRecommendationEvaluator.Assessment validateSelection(
            RentalOrder order, EquipmentRecommendationSelectionDTO selection) {
        return validateSelection(order, selection, false);
    }

    /**
     * 保存编辑订单时由事务内已锁定的原订单提供去程事实；新建、导入和自动绑机始终传 false。
     */
    EquipmentRecommendationEvaluator.Assessment validateSelection(
            RentalOrder order, EquipmentRecommendationSelectionDTO selection,
            boolean originalEquipmentAlreadyDispatched) {
        if (order == null || order.getEquipmentId() == null
                || order.getStartDate() == null || order.getEndDate() == null) {
            throw new IllegalArgumentException("请选择设备和完整租期");
        }
        if (selection != null
                && !Objects.equals(order.getEquipmentId(), selection.getEquipmentId())) {
            throw new IllegalArgumentException("推荐设备与订单设备不一致，请刷新后重新采用推荐");
        }
        Equipment equipment = equipmentRepository.findByIdForUpdate(order.getEquipmentId());
        if (equipment == null) throw new IllegalArgumentException("推荐设备已不存在，请刷新设备列表");
        List<RentalOrder> orders = rentalOrderRepository.findSchedulingOrdersForUpdate(order.getEquipmentId());
        EquipmentRecommendationEvaluator.Request request = new EquipmentRecommendationEvaluator.Request();
        request.setPickupMethod(order.getPickupMethod());
        request.setStartDate(order.getStartDate());
        request.setEndDate(order.getEndDate());
        request.setSendEstimateDays(order.getSendEstimateDays());
        request.setReturnEstimateDays(order.getReturnEstimateDays());
        request.setExcludeOrderId(order.getId());
        request.setInitialDispatchCompleted(originalEquipmentAlreadyDispatched);
        request.setDirectSourceOrdinaryReturnStarted(DirectShipHandoffPolicy.hasOrdinaryReturnStarted(order));
        request.setEvaluationTime(LocalDateTime.now(DirectShipHandoffPolicy.BUSINESS_ZONE));
        request.setTemporaryOccupancies(toEvaluationTemporary(order.getRecommendationTemporaryOccupancies()));
        applyProtectedEdges(request,
                directShipPlanRepository.findPlannedByEquipmentIdForUpdate(order.getEquipmentId()));
        EquipmentRecommendationEvaluator.Assessment fresh = evaluator.evaluate(equipment, orders, request, LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")));
        if (!fresh.isEligible()) {
            throw new IllegalArgumentException("推荐档期现场已变化：" + displayBlockedReason(fresh));
        }
        if (selection == null) {
            if (fresh.isPreviousDirectShipMandatory() || fresh.isNextDirectShipMandatory()) {
                throw new IllegalArgumentException("当前设备需直发交接，请先采用推荐并确认直发计划");
            }
            return fresh;
        }
        if (!sameNeighbor(fresh.getPrevious(), fresh.getPreviousTemporaryKey(),
                    selection.getPreviousOrderId(), selection.getPreviousTemporaryKey())
                || !sameNeighbor(fresh.getNext(), fresh.getNextTemporaryKey(),
                    selection.getNextOrderId(), selection.getNextTemporaryKey())
                || fresh.isPreviousDirectShipRequired() != Boolean.TRUE.equals(selection.getPreviousDirectShip())
                || fresh.isNextDirectShipRequired() != Boolean.TRUE.equals(selection.getNextDirectShip())
                || (selection.getPreviousTransportDays() != null
                    && fresh.getPreviousTransportDays() != normalizeDays(selection.getPreviousTransportDays()))
                || (selection.getNextTransportDays() != null
                    && fresh.getNextTransportDays() != normalizeDays(selection.getNextTransportDays()))) {
            throw new IllegalArgumentException("推荐档期现场已变化，请刷新后重新采用推荐");
        }
        return fresh;
    }

    /**
     * 自动入库不创建直发计划，只接受仓内流转本身可行、且没有占用既有直发边的设备。
     * 方法在设备锁和排程当前读下复核，供自动匹配在最终占用前做同规则筛选。
     */
    public boolean isAutoAssignmentWarehouseFeasible(Long equipmentId, LocalDate startDate, LocalDate endDate,
                                                      Integer sendEstimateDays, Integer returnEstimateDays) {
        if (equipmentId == null || equipmentId <= 0 || startDate == null || endDate == null
                || endDate.isBefore(startDate)) {
            return false;
        }
        RentalOrder candidate = new RentalOrder();
        candidate.setEquipmentId(equipmentId);
        candidate.setStartDate(startDate);
        candidate.setEndDate(endDate);
        candidate.setSendEstimateDays(sendEstimateDays);
        candidate.setReturnEstimateDays(returnEstimateDays);
        candidate.setStatus("PENDING");
        try {
            validateSelection(candidate, null);
            return true;
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    static boolean initialDispatchCompleted(RentalOrder order) {
        if (order == null) return false;
        if (order.getSendTime() != null) return true;
        String status = order.getStatus();
        return "SHIPPED".equalsIgnoreCase(status)
                || "DELIVERED".equalsIgnoreCase(status)
                || "RETURNING".equalsIgnoreCase(status)
                || "COMPLETED".equalsIgnoreCase(status);
    }

    private RentalOrder requireAccessibleEditedOrder(Long excludeOrderId) {
        if (excludeOrderId == null) return null;
        RentalOrder order = rentalOrderRepository.selectById(excludeOrderId);
        if (order == null || Boolean.TRUE.equals(order.getDeleteStatus())) {
            throw new IllegalArgumentException("编辑订单不存在");
        }
        if (!DataScope.canViewOrder(order)) {
            throw new IllegalArgumentException("无权查看该编辑订单");
        }
        return order;
    }

    private static int normalizeDays(Integer value) {
        return value == null ? 0 : Math.max(0, value);
    }

    private static boolean sameNeighbor(RentalOrder order, String temporaryKey,
                                        Long selectedId, String selectedTemporaryKey) {
        if (order != null) {
            return Objects.equals(order.getId(), selectedId)
                    || (selectedId == null && selectedTemporaryKey != null
                    && selectedTemporaryKey.equals(order.getOrderNo()));
        }
        return selectedId == null && Objects.equals(temporaryKey, selectedTemporaryKey);
    }

    private static void validateRequest(EquipmentRecommendationRequest request) {
        if (request == null || request.getCategoryId() == null) throw new IllegalArgumentException("请选择设备分类");
        if (request.getStartDate() == null || request.getEndDate() == null) throw new IllegalArgumentException("请选择完整租期");
        if (request.getEndDate().isBefore(request.getStartDate())) throw new IllegalArgumentException("租赁结束日期不能早于开始日期");
        if (negative(request.getSendEstimateDays()) || negative(request.getReturnEstimateDays())) {
            throw new IllegalArgumentException("物流时效必须大于等于0天");
        }
    }

    private static boolean negative(Integer value) {
        return value != null && value < 0;
    }

    private static EquipmentRecommendationEvaluator.Request toEvaluationRequest(EquipmentRecommendationRequest source) {
        EquipmentRecommendationEvaluator.Request target = new EquipmentRecommendationEvaluator.Request();
        target.setCalendarOnly(true);
        target.setPickupMethod(source.getPickupMethod());
        target.setStartDate(source.getStartDate());
        target.setEndDate(source.getEndDate());
        target.setSendEstimateDays(source.getSendEstimateDays());
        target.setReturnEstimateDays(source.getReturnEstimateDays());
        target.setExcludeOrderId(source.getExcludeOrderId());
        target.setEvaluationTime(LocalDateTime.now(DirectShipHandoffPolicy.BUSINESS_ZONE));
        List<EquipmentRecommendationEvaluator.TemporaryOccupancy> temporary = new ArrayList<>();
        if (source.getTemporaryOccupancies() != null) {
            for (EquipmentRecommendationRequest.TemporaryOccupancyDTO item : source.getTemporaryOccupancies()) {
                if (item == null || !OrderStatusRules.occupiesSchedule(item.getStatus())) continue;
                EquipmentRecommendationEvaluator.TemporaryOccupancy value = new EquipmentRecommendationEvaluator.TemporaryOccupancy();
                value.setKey(item.getKey());
                value.setEquipmentId(item.getEquipmentId());
                value.setStartDate(item.getStartDate());
                value.setEndDate(item.getEndDate());
                value.setSendEstimateDays(item.getSendEstimateDays());
                value.setReturnEstimateDays(item.getReturnEstimateDays());
                temporary.add(value);
            }
        }
        target.setTemporaryOccupancies(temporary);
        return target;
    }

    private static List<EquipmentRecommendationEvaluator.TemporaryOccupancy> toEvaluationTemporary(
            List<EquipmentRecommendationRequest.TemporaryOccupancyDTO> source) {
        if (source == null || source.isEmpty()) return Collections.emptyList();
        List<EquipmentRecommendationEvaluator.TemporaryOccupancy> result = new ArrayList<>();
        for (EquipmentRecommendationRequest.TemporaryOccupancyDTO item : source) {
            if (item == null || !OrderStatusRules.occupiesSchedule(item.getStatus())) continue;
            EquipmentRecommendationEvaluator.TemporaryOccupancy value =
                    new EquipmentRecommendationEvaluator.TemporaryOccupancy();
            value.setKey(item.getKey());
            value.setEquipmentId(item.getEquipmentId());
            value.setStartDate(item.getStartDate());
            value.setEndDate(item.getEndDate());
            value.setSendEstimateDays(item.getSendEstimateDays());
            value.setReturnEstimateDays(item.getReturnEstimateDays());
            result.add(value);
        }
        return result;
    }

    private static void applyProtectedEdges(EquipmentRecommendationEvaluator.Request request,
                                              List<EquipmentDirectShipPlan> plans) {
        if (plans == null) return;
        for (EquipmentDirectShipPlan plan : plans) {
            if (plan == null || plan.getFromOrderId() == null || plan.getToOrderId() == null) continue;
            request.getProtectedDirectShipEdges().put(plan.getFromOrderId(), plan.getToOrderId());
        }
    }

    private static EquipmentRecommendationVO.Candidate toCandidate(
            EquipmentRecommendationEvaluator.Assessment assessment, int rank, boolean best) {
        EquipmentRecommendationVO.Candidate value = new EquipmentRecommendationVO.Candidate();
        Equipment equipment = assessment.getEquipment();
        value.setEquipmentId(equipment == null ? null : equipment.getId());
        value.setEquipmentName(equipment == null ? null : equipment.getName());
        value.setEquipmentSn(equipment == null ? null : equipment.getSn());
        value.setEquipmentStatus(equipment == null ? null : equipment.getStatus());
        value.setRank(rank);
        value.setAlgorithmBest(best);
        value.setEligible(assessment.isEligible());
        value.setBlockedReasonCode(assessment.getBlockedReasonCode());
        value.setBlockingOrder(toNeighbor(assessment.getBlockingOrder()));
        value.setBlockedReason(displayBlockedReason(assessment));
        value.setPrevious(toNeighbor(assessment.getPrevious()));
        value.setNext(toNeighbor(assessment.getNext()));
        value.setPreviousTemporary(assessment.isPreviousTemporary());
        value.setNextTemporary(assessment.isNextTemporary());
        value.setPreviousTemporaryKey(assessment.getPreviousTemporaryKey());
        value.setNextTemporaryKey(assessment.getNextTemporaryKey());
        value.setPreviousTemporaryStartDate(assessment.getPreviousTemporaryStartDate());
        value.setPreviousTemporaryEndDate(assessment.getPreviousTemporaryEndDate());
        value.setNextTemporaryStartDate(assessment.getNextTemporaryStartDate());
        value.setNextTemporaryEndDate(assessment.getNextTemporaryEndDate());
        value.setPreviousDirectShipRequired(assessment.isPreviousDirectShipRequired());
        value.setNextDirectShipRequired(assessment.isNextDirectShipRequired());
        value.setPreviousTransportDays(assessment.getPreviousTransportDays());
        value.setNextTransportDays(assessment.getNextTransportDays());
        value.setPreviousRemainingDays(assessment.getPreviousRemainingDays());
        value.setNextRemainingDays(assessment.getNextRemainingDays());
        value.setTotalRemainingDays(assessment.getTotalRemainingDays());
        value.setExpectedShipmentCount(assessment.getExpectedShipmentCount());
        value.setNoNextOrder(assessment.isNoNextOrder());
        value.setReasonText(assessment.getReasonText());
        return value;
    }

    /** 冲突日期始终可见；订单号仅在原数据范围允许时返回。 */
    private static String displayBlockedReason(EquipmentRecommendationEvaluator.Assessment assessment) {
        if (assessment == null) return null;
        LocalDate start = assessment.getBlockingStartDate();
        LocalDate end = assessment.getBlockingEndDate();
        if (start == null || end == null) return assessment.getBlockedReason();
        RentalOrder blocking = assessment.getBlockingOrder();
        if (blocking != null) {
            String orderNo = DataScope.canViewOrder(blocking) ? blocking.getOrderNo() : null;
            String prefix = orderNo == null || orderNo.trim().isEmpty()
                    ? "与已确认订单的租期 "
                    : "与订单 " + orderNo + " 的租期 ";
            return prefix + start + "～" + end + " 重叠";
        }
        return "与本批次其他已确认订单的租期 " + start + "～" + end + " 重叠";
    }

    private static EquipmentRecommendationVO.Neighbor toNeighbor(RentalOrder order) {
        if (order == null) return null;
        EquipmentRecommendationVO.Neighbor value = new EquipmentRecommendationVO.Neighbor();
        value.setOrderId(order.getId());
        value.setStartDate(order.getStartDate());
        value.setEndDate(order.getEndDate());
        value.setStatus(order.getStatus());
        boolean visible = DataScope.canViewOrder(order);
        value.setDetailsVisible(visible);
        value.setOrderNo(visible ? order.getOrderNo() : null);
        return value;
    }

    private static String firstBlockedReason(List<EquipmentRecommendationVO.Candidate> unavailable) {
        if (unavailable == null || unavailable.isEmpty()) return "当前分类没有合格候选设备";
        Map<String, Integer> counts = new HashMap<>();
        for (EquipmentRecommendationVO.Candidate item : unavailable) {
            String reason = item.getBlockedReason() == null ? "档期不满足" : item.getBlockedReason();
            counts.put(reason, counts.getOrDefault(reason, 0) + 1);
        }
        return counts.entrySet().stream().max(Map.Entry.comparingByValue())
                .map(e -> "当前没有合格候选：" + e.getKey()).orElse("当前分类没有合格候选设备");
    }
}
