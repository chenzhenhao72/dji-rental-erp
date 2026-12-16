package com.dji.service;

import com.dji.common.dto.EquipmentRecommendationRequest;
import com.dji.common.dto.EquipmentRecommendationSelectionDTO;
import com.dji.common.vo.EquipmentRecommendationVO.ConsolidationMetrics;
import com.dji.common.vo.SchedulePlacementPreviewVO;
import com.dji.entity.Equipment;
import com.dji.entity.EquipmentDirectShipPlan;
import com.dji.entity.RentalOrder;
import com.dji.service.EquipmentRecommendationService.CategorySnapshot;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Pure two-order swap search.  Both source orders are removed before either target placement is
 * evaluated, so an infeasible intermediate single move never hides a feasible final swap.
 */
@Component
public class ScheduleTwoOrderSwapPlanner {
    public static final String PLAN_KIND = "TWO_ORDER_SWAP";
    public static final String ALGORITHM_VERSION = "two-order-swap-v1";
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules()
            .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
    private final EquipmentRecommendationEvaluator evaluator = new EquipmentRecommendationEvaluator();
    private final ScheduleConsolidationScorer scorer = new ScheduleConsolidationScorer();
    private final EquipmentRecommendationService hashing = new EquipmentRecommendationService(null, null, null, evaluator);

    public List<SchedulePlacementPreviewVO.Plan> find(CategorySnapshot snapshot, Set<Long> movableOrderIds) {
        Context context = context(snapshot, movableOrderIds);
        List<SchedulePlacementPreviewVO.Plan> result = new ArrayList<>();
        for (int i = 0; i < context.movable.size(); i++) {
            for (int j = i + 1; j < context.movable.size(); j++) {
                RentalOrder first = context.movable.get(i), second = context.movable.get(j);
                if (Objects.equals(first.getEquipmentId(), second.getEquipmentId())) continue;
                // A group swap is only needed when the two assignments block each other's
                // rental/logistics window. Independent moves remain the legacy selector's job.
                if (!dependentWindows(first, second)) continue;
                SchedulePlacementPreviewVO.Plan plan = plan(context, first.getId(), second.getId());
                if (plan != null) result.add(plan);
            }
        }
        result.sort((a, b) -> {
            int value = ScheduleConsolidationScorer.compare(a.getAfter(), b.getAfter());
            if (value == 0) value = a.getPairKey().compareTo(b.getPairKey());
            return value;
        });
        return result;
    }

    /** Deterministic locked recheck. No search result supplied by the browser is trusted. */
    public SchedulePlacementPreviewVO.Plan rebuild(CategorySnapshot snapshot, Set<Long> movableOrderIds,
                                                    String pairKey) {
        if (pairKey == null) throw stale();
        String[] ids = pairKey.split(":", -1);
        if (ids.length != 2) throw stale();
        try {
            Context context = context(snapshot, movableOrderIds);
            SchedulePlacementPreviewVO.Plan plan = plan(context, Long.valueOf(ids[0]), Long.valueOf(ids[1]));
            if (plan == null || !pairKey.equals(plan.getPairKey())) throw stale();
            return plan;
        } catch (NumberFormatException error) {
            throw stale();
        }
    }

    /** Feasibility-only reverse check used by grouped rollback; it deliberately ignores benefit. */
    public boolean isFeasibleSwap(CategorySnapshot snapshot, Set<Long> movableOrderIds, String pairKey) {
        if (pairKey == null) return false;
        String[] ids = pairKey.split(":", -1);
        if (ids.length != 2) return false;
        try {
            Context context = context(snapshot, movableOrderIds);
            Long firstId = Long.valueOf(ids[0]), secondId = Long.valueOf(ids[1]);
            RentalOrder first = context.orders.get(firstId), second = context.orders.get(secondId);
            if (first == null || second == null || Objects.equals(first.getEquipmentId(), second.getEquipmentId())) return false;
            Map<Long,Long> assignments = new LinkedHashMap<>();
            assignments.put(firstId, second.getEquipmentId()); assignments.put(secondId, first.getEquipmentId());
            FinalGraph restored = graph(context, assignments);
            if (restored == null) return false;
            Map<Long,Long> existingEdges = new HashMap<>();
            for (EquipmentDirectShipPlan p : snapshot.getPlans())
                if (protectedPlan(p)) existingEdges.put(p.getFromOrderId(),p.getToOrderId());
            for (RentalOrder order : snapshot.getOrders())
                if (order.getDirectShipToOrderId()!=null) existingEdges.put(order.getId(),order.getDirectShipToOrderId());
            for (Map.Entry<Long,EquipmentRecommendationEvaluator.Assessment> entry : restored.assessments.entrySet()) {
                EquipmentRecommendationEvaluator.Assessment a = entry.getValue();
                RentalOrder current = context.orders.get(entry.getKey());
                if (a.isPreviousDirectShipMandatory() && !represented(Collections.emptySet(),existingEdges,a.getPrevious(),current)) return false;
                if (a.isNextDirectShipMandatory() && !represented(Collections.emptySet(),existingEdges,current,a.getNext())) return false;
            }
            return true;
        } catch (RuntimeException error) { return false; }
    }

    private Context context(CategorySnapshot snapshot, Set<Long> allowed) {
        if (snapshot == null || snapshot.getCategoryId() == null) throw stale();
        Context context = new Context();
        context.snapshot = snapshot;
        context.allowed = new TreeSet<>(allowed == null ? Collections.emptySet() : allowed);
        context.equipment = snapshot.getEquipment().stream()
                .filter(e -> !blocked(e))
                .sorted(Comparator.comparing(Equipment::getId)).collect(Collectors.toList());
        for (Equipment equipment : context.equipment) context.devices.put(equipment.getId(), equipment);
        Set<Long> protectedOrders = protectedOrders(snapshot);
        context.existingEdges = new HashMap<>();
        for (EquipmentDirectShipPlan plan : snapshot.getPlans()) {
            if (protectedPlan(plan)) context.existingEdges.put(plan.getFromOrderId(), plan.getToOrderId());
        }
        for (RentalOrder order : snapshot.getOrders()) {
            context.orders.put(order.getId(), order);
            if (order.getEquipmentId() != null) context.ordersByEquipment
                    .computeIfAbsent(order.getEquipmentId(), ignored -> new ArrayList<>()).add(order);
            if (order.getDirectShipToOrderId() != null)
                context.existingEdges.put(order.getId(), order.getDirectShipToOrderId());
        }
        context.movable = snapshot.getOrders().stream()
                .filter(order -> context.allowed.contains(order.getId()))
                .filter(order -> movable(order, snapshot.getToday()))
                .filter(order -> context.devices.containsKey(order.getEquipmentId()))
                .filter(order -> !protectedOrders.contains(order.getId()))
                .sorted(Comparator.comparing(RentalOrder::getId)).collect(Collectors.toList());

        EquipmentRecommendationRequest horizon = horizon(snapshot);
        context.end = scorer.evaluationEnd(snapshot, horizon);
        context.before = scorer.score(snapshot, horizon, null, null, context.end);
        context.basis = hash(ALGORITHM_VERSION + "|" + hashing.basisHash(snapshot, horizon)
                + "|" + json(context.allowed));
        return context;
    }

    private SchedulePlacementPreviewVO.Plan plan(Context context, Long firstId, Long secondId) {
        RentalOrder first = context.orders.get(firstId), second = context.orders.get(secondId);
        if (first == null || second == null || !context.allowed.contains(firstId) || !context.allowed.contains(secondId)
                || !context.movable.contains(first) || !context.movable.contains(second)
                || Objects.equals(first.getEquipmentId(), second.getEquipmentId())) return null;

        Map<Long, Long> assignments = new LinkedHashMap<>();
        assignments.put(first.getId(), second.getEquipmentId());
        assignments.put(second.getId(), first.getEquipmentId());
        FinalGraph graph = graph(context, assignments);
        if (graph == null) return null;
        EquipmentRecommendationRequest horizon = horizon(graph.snapshot);
        ConsolidationMetrics after = scorer.score(graph.snapshot, horizon, null, null, context.end);
        if (ScheduleConsolidationScorer.compare(after, context.before) >= 0) return null;

        SchedulePlacementPreviewVO.Plan result = new SchedulePlacementPreviewVO.Plan();
        result.setPlanKind(PLAN_KIND);
        result.setPairKey(pairKey(firstId, secondId));
        result.setAlgorithmVersion(ALGORITHM_VERSION);
        result.setBefore(context.before);
        result.setAfter(after);
        result.setEvaluationStart(context.snapshot.getToday());
        result.setEvaluationEnd(context.end);
        for (Long orderId : new TreeSet<>(assignments.keySet())) {
            RentalOrder source = context.orders.get(orderId);
            Equipment from = context.devices.get(source.getEquipmentId());
            Equipment to = context.devices.get(assignments.get(orderId));
            SchedulePlacementPreviewVO.Move move = new SchedulePlacementPreviewVO.Move();
            move.setOrderId(source.getId());
            move.setOrderNo(source.getOrderNo());
            move.setFromEquipmentId(from.getId());
            move.setFromEquipmentName(from.getName());
            move.setToEquipmentId(to.getId());
            move.setToEquipmentName(to.getName());
            move.setToEquipmentSn(to.getSn());
            move.setStartDate(source.getStartDate());
            move.setEndDate(source.getEndDate());
            move.setSelection(selection(to.getId(), graph.assessments.get(orderId)));
            result.setDirectShipmentRequired(result.isDirectShipmentRequired() || direct(move.getSelection()));
            result.getMoves().add(move);
        }
        result.setVersion(hash(context.basis + "|" + json(result)));
        return result;
    }

    private FinalGraph graph(Context context, Map<Long, Long> assignments) {
        List<RentalOrder> orders = new ArrayList<>();
        Map<Long, RentalOrder> afterById = new HashMap<>();
        for (RentalOrder source : context.snapshot.getOrders()) {
            RentalOrder after = source;
            Long destination = assignments.get(source.getId());
            if (destination != null) {
                after = new RentalOrder();
                BeanUtils.copyProperties(source, after);
                after.setEquipmentId(destination);
            }
            orders.add(after);
            afterById.put(after.getId(), after);
        }
        Set<Long> affectedDevices = new HashSet<>();
        for (Map.Entry<Long, Long> move : assignments.entrySet()) {
            RentalOrder source = context.orders.get(move.getKey());
            affectedDevices.add(source.getEquipmentId());
            affectedDevices.add(move.getValue());
        }
        if (!protectedEdgesValid(context, assignments, affectedDevices)) return null;

        List<EquipmentDirectShipPlan> plans = new ArrayList<>(context.snapshot.getPlans());
        FinalGraph graph = new FinalGraph();
        Map<Long, List<RentalOrder>> afterByEquipment = ordersByEquipment(context, assignments, afterById, affectedDevices);
        for (Long equipmentId : affectedDevices) {
            Equipment equipment = context.devices.get(equipmentId);
            if (equipment == null) return null;
            List<RentalOrder> deviceOrders = afterByEquipment.getOrDefault(equipmentId, Collections.emptyList());
            for (RentalOrder order : deviceOrders) {
                if (!ScheduleConsolidationScorer.active(order)) continue;
                EquipmentRecommendationEvaluator.Request request = new EquipmentRecommendationEvaluator.Request();
                request.setPickupMethod(order.getPickupMethod());
                request.setStartDate(order.getStartDate());
                request.setEndDate(order.getEndDate());
                request.setSendEstimateDays(order.getSendEstimateDays());
                request.setReturnEstimateDays(order.getReturnEstimateDays());
                request.setExcludeOrderId(order.getId());
                request.setProtectedDirectShipEdges(context.existingEdges);
                request.setInitialDispatchCompleted(initialDispatchCompleted(order));
                request.setDirectSourceOrdinaryReturnStarted(DirectShipHandoffPolicy.hasOrdinaryReturnStarted(order));
                request.setEvaluationTime(LocalDateTime.now(DirectShipHandoffPolicy.BUSINESS_ZONE));
                EquipmentRecommendationEvaluator.Assessment assessment = evaluator.evaluate(equipment, deviceOrders, request,
                        context.snapshot.getToday());
                if (!assessment.isEligible()) return null;
                graph.assessments.put(order.getId(), assessment);
                if (assessment.isPreviousDirectShipMandatory()
                        && !represented(assignments.keySet(), context.existingEdges, assessment.getPrevious(), order)) return null;
                if (assessment.isNextDirectShipMandatory()
                        && !represented(assignments.keySet(), context.existingEdges, order, assessment.getNext())) return null;
                if (assignments.containsKey(order.getId())) {
                    if (assessment.isPreviousDirectShipRequired()) addEdge(plans, order.getEquipmentId(),
                            assessment.getPrevious(), order, assessment.getPreviousTransportDays());
                    if (assessment.isNextDirectShipRequired()) addEdge(plans, order.getEquipmentId(),
                            order, assessment.getNext(), assessment.getNextTransportDays());
                }
            }
        }
        graph.snapshot = new CategorySnapshot(context.snapshot.getCategoryId(), context.snapshot.getEquipment(),
                orders, plans, context.snapshot.getToday());
        return graph;
    }

    private static Map<Long, List<RentalOrder>> ordersByEquipment(Context context, Map<Long, Long> assignments,
                                                                   Map<Long, RentalOrder> afterById,
                                                                   Set<Long> affectedDevices) {
        Map<Long, List<RentalOrder>> result = new HashMap<>();
        for (Long equipmentId : affectedDevices) {
            List<RentalOrder> deviceOrders = new ArrayList<>();
            for (RentalOrder source : context.ordersByEquipment.getOrDefault(equipmentId, Collections.emptyList())) {
                RentalOrder after = afterById.get(source.getId());
                if (after != null && Objects.equals(equipmentId, after.getEquipmentId())) deviceOrders.add(after);
            }
            for (Map.Entry<Long, Long> assignment : assignments.entrySet()) {
                RentalOrder source = context.orders.get(assignment.getKey());
                if (!Objects.equals(source.getEquipmentId(), equipmentId)
                        && Objects.equals(assignment.getValue(), equipmentId)) {
                    deviceOrders.add(afterById.get(assignment.getKey()));
                }
            }
            result.put(equipmentId, deviceOrders);
        }
        return result;
    }

    private static EquipmentRecommendationRequest horizon(CategorySnapshot snapshot) {
        EquipmentRecommendationRequest request = new EquipmentRecommendationRequest();
        request.setCategoryId(snapshot.getCategoryId());
        request.setStartDate(snapshot.getToday());
        request.setEndDate(snapshot.getToday());
        request.setPickupMethod("SELF");
        request.setSendEstimateDays(0);
        request.setReturnEstimateDays(0);
        return request;
    }

    private static EquipmentRecommendationSelectionDTO selection(Long equipmentId,
                                                                  EquipmentRecommendationEvaluator.Assessment assessment) {
        EquipmentRecommendationSelectionDTO value = new EquipmentRecommendationSelectionDTO();
        value.setEquipmentId(equipmentId);
        if (assessment.getPrevious() != null) value.setPreviousOrderId(assessment.getPrevious().getId());
        if (assessment.getNext() != null) value.setNextOrderId(assessment.getNext().getId());
        value.setPreviousDirectShip(assessment.isPreviousDirectShipRequired());
        value.setNextDirectShip(assessment.isNextDirectShipRequired());
        value.setPreviousTransportDays(assessment.getPreviousTransportDays());
        value.setNextTransportDays(assessment.getNextTransportDays());
        return value;
    }

    private static Set<Long> protectedOrders(CategorySnapshot snapshot) {
        Set<Long> result = new HashSet<>();
        for (EquipmentDirectShipPlan plan : snapshot.getPlans()) {
            if (!protectedPlan(plan)) continue;
            result.add(plan.getFromOrderId());
            result.add(plan.getToOrderId());
        }
        for (RentalOrder order : snapshot.getOrders()) {
            if (order.getDirectShipToOrderId() == null) continue;
            result.add(order.getId());
            result.add(order.getDirectShipToOrderId());
        }
        return result;
    }

    private static boolean movable(RentalOrder order, LocalDate today) {
        return ScheduleConsolidationScorer.active(order) && "CONFIRMED".equals(order.getStatus())
                && order.getEndDate() != null && !order.getEndDate().isBefore(today)
                && order.getSendTime() == null
                && (order.getTrackingNoSend() == null || order.getTrackingNoSend().trim().isEmpty());
    }

    private static boolean dependentWindows(RentalOrder first, RentalOrder second) {
        LocalDate firstStart = first.getStartDate().minusDays(ScheduleConsolidationScorer.days(first.getSendEstimateDays()));
        LocalDate firstEnd = first.getEndDate().plusDays(ScheduleConsolidationScorer.days(first.getReturnEstimateDays()));
        LocalDate secondStart = second.getStartDate().minusDays(ScheduleConsolidationScorer.days(second.getSendEstimateDays()));
        LocalDate secondEnd = second.getEndDate().plusDays(ScheduleConsolidationScorer.days(second.getReturnEstimateDays()));
        return !firstEnd.isBefore(secondStart) && !secondEnd.isBefore(firstStart);
    }

    private static boolean blocked(Equipment equipment) {
        return equipment == null || Boolean.TRUE.equals(equipment.getDeleteStatus())
                || Arrays.asList("DISABLED", "SOLD", "BROKEN", "MAINTENANCE").contains(
                equipment.getStatus() == null ? "" : equipment.getStatus().toUpperCase());
    }

    private static boolean initialDispatchCompleted(RentalOrder order) {
        return order.getSendTime() != null || order.getTrackingNoSend() != null && !order.getTrackingNoSend().trim().isEmpty()
                || Arrays.asList("SHIPPED", "DELIVERED", "RETURNING", "SENT").contains(order.getStatus());
    }

    private static boolean represented(Set<Long> changed, Map<Long, Long> existing,
                                       RentalOrder from, RentalOrder to) {
        return from != null && to != null && (changed.contains(from.getId()) || changed.contains(to.getId())
                || Objects.equals(existing.get(from.getId()), to.getId()));
    }

    private static void addEdge(List<EquipmentDirectShipPlan> plans, Long equipmentId,
                                RentalOrder from, RentalOrder to, int days) {
        if (from == null || to == null) return;
        if (plans.stream().anyMatch(plan -> protectedPlan(plan)
                && Objects.equals(plan.getFromOrderId(), from.getId())
                && Objects.equals(plan.getToOrderId(), to.getId()))) return;
        EquipmentDirectShipPlan edge = new EquipmentDirectShipPlan();
        edge.setEquipmentId(equipmentId);
        edge.setFromOrderId(from.getId());
        edge.setToOrderId(to.getId());
        edge.setMinTransportDays(Math.max(2, days));
        edge.setStatus("PLANNED");
        edge.setDeleteStatus(false);
        plans.add(edge);
    }

    private static boolean protectedEdgesValid(Context context, Map<Long, Long> assignments,
                                                Set<Long> affectedDevices) {
        for (EquipmentDirectShipPlan plan : context.snapshot.getPlans()) {
            if (!protectedPlan(plan)) continue;
            RentalOrder from = context.orders.get(plan.getFromOrderId()), to = context.orders.get(plan.getToOrderId());
            if (from == null || to == null) {
                if (affectedDevices.contains(plan.getEquipmentId())) return false;
                continue;
            }
            Long fromDevice = assignments.getOrDefault(from.getId(), from.getEquipmentId());
            Long toDevice = assignments.getOrDefault(to.getId(), to.getEquipmentId());
            if (!affectedDevices.contains(fromDevice) && !affectedDevices.contains(toDevice)) continue;
            if (!Objects.equals(fromDevice, toDevice)
                    || from.getEndDate() == null || to.getStartDate() == null) return false;
            int required = Math.max(2, Math.max(plan.getMinTransportDays() == null ? 2 : plan.getMinTransportDays(),
                    Math.max(ScheduleConsolidationScorer.days(from.getReturnEstimateDays()),
                            ScheduleConsolidationScorer.days(to.getSendEstimateDays()))));
            if (java.time.temporal.ChronoUnit.DAYS.between(from.getEndDate(), to.getStartDate()) - 1 < required) return false;
        }
        return true;
    }

    private static boolean protectedPlan(EquipmentDirectShipPlan plan) {
        return plan != null && (plan.getStatus() == null || "PLANNED".equalsIgnoreCase(plan.getStatus())
                || "EXECUTED".equalsIgnoreCase(plan.getStatus()));
    }

    private static boolean direct(EquipmentRecommendationSelectionDTO selection) {
        return Boolean.TRUE.equals(selection.getPreviousDirectShip())
                || Boolean.TRUE.equals(selection.getNextDirectShip());
    }

    private static String pairKey(Long first, Long second) {
        return first < second ? first + ":" + second : second + ":" + first;
    }

    private static String json(Object value) {
        try { return MAPPER.writeValueAsString(value); }
        catch (Exception error) { throw new IllegalStateException(error); }
    }

    private static String hash(String value) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder();
            for (byte valueByte : bytes) result.append(String.format("%02x", valueByte & 255));
            return result.toString();
        } catch (Exception error) { throw new IllegalStateException(error); }
    }

    private static IllegalArgumentException stale() {
        return new IllegalArgumentException("双单互换方案已变化，请重新预览");
    }

    private static class Context {
        CategorySnapshot snapshot;
        Set<Long> allowed;
        List<Equipment> equipment;
        List<RentalOrder> movable;
        Map<Long, Equipment> devices = new HashMap<>();
        Map<Long, RentalOrder> orders = new HashMap<>();
        Map<Long, List<RentalOrder>> ordersByEquipment = new HashMap<>();
        Map<Long, Long> existingEdges = new HashMap<>();
        LocalDate end;
        ConsolidationMetrics before;
        String basis;
    }

    private static class FinalGraph {
        CategorySnapshot snapshot;
        Map<Long, EquipmentRecommendationEvaluator.Assessment> assessments = new HashMap<>();
    }
}
