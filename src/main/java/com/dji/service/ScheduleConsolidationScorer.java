package com.dji.service;

import com.dji.common.OrderStatusRules;
import com.dji.common.dto.EquipmentRecommendationRequest;
import com.dji.common.vo.EquipmentRecommendationVO.ConsolidationMetrics;
import com.dji.entity.Equipment;
import com.dji.entity.EquipmentDirectShipPlan;
import com.dji.entity.RentalOrder;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Pure category-wide, inclusive-day score. Stable IDs are never a business benefit. */
public class ScheduleConsolidationScorer {
    public static final String ALGORITHM_VERSION = "category-consolidation-v2";

    public static int compare(ConsolidationMetrics a, ConsolidationMetrics b) {
        int c = Integer.compare(a.getOccupiedDeviceCount(), b.getOccupiedDeviceCount());
        if (c != 0) return c;
        c = Integer.compare(a.getInternalGapCount(), b.getInternalGapCount());
        if (c != 0) return c;
        c = Long.compare(b.getIdleLengthSquared(), a.getIdleLengthSquared());
        return c != 0 ? c : Integer.compare(a.getShipmentCount(), b.getShipmentCount());
    }

    public LocalDate evaluationEnd(EquipmentRecommendationService.CategorySnapshot snapshot,
                                   EquipmentRecommendationRequest request) {
        LocalDate end = snapshot.getToday();
        Map<String, Occupancy> blocks = blocks(snapshot, request, null);
        List<DirectEdge> edges = applyExistingEdges(snapshot, blocks);
        for (Occupancy o : blocks.values()) if (o.active) end = later(end, o.effectiveEnd);
        for (DirectEdge edge : edges) {
            Occupancy from=blocks.get(edge.from),to=blocks.get(edge.to);
            if (from.active || to.active) end=later(end,to.rentStart.minusDays(1));
        }
        return later(end, request.getEndDate().plusDays(days(request.getReturnEstimateDays())));
    }

    /** target null scores the existing category (draft omitted); a target replaces the excluded order. */
    public ConsolidationMetrics score(EquipmentRecommendationService.CategorySnapshot snapshot,
                                      EquipmentRecommendationRequest request, Long targetEquipmentId,
                                      EquipmentRecommendationEvaluator.Assessment assessment) {
        return score(snapshot, request, targetEquipmentId, assessment, evaluationEnd(snapshot, request));
    }

    /** A round freezes its horizon before simulating any move. */
    public ConsolidationMetrics score(EquipmentRecommendationService.CategorySnapshot snapshot,
                                      EquipmentRecommendationRequest request, Long targetEquipmentId,
                                      EquipmentRecommendationEvaluator.Assessment assessment, LocalDate end) {
        LocalDate start = snapshot.getToday();
        Map<Long, List<Interval>> byDevice = new HashMap<>();
        for (Equipment e : snapshot.getEquipment()) byDevice.put(e.getId(), new ArrayList<>());
        Map<String, Occupancy> blocks = blocks(snapshot, request, targetEquipmentId);
        List<DirectEdge> edges = applyExistingEdges(snapshot, blocks);
        if (targetEquipmentId != null && assessment != null) {
            String draftKey = request.getExcludeOrderId() == null ? "DRAFT" : orderKey(request.getExcludeOrderId());
            if (assessment.isPreviousDirectShipRequired()) applyDirect(blocks,
                    assessment.getPrevious() == null ? temporaryKey(assessment.getPreviousTemporaryKey())
                            : orderKey(assessment.getPrevious().getId()), draftKey,
                    assessment.getPreviousTransportDays(), edges);
            if (assessment.isNextDirectShipRequired()) applyDirect(blocks, draftKey,
                    assessment.getNext() == null ? temporaryKey(assessment.getNextTemporaryKey())
                            : orderKey(assessment.getNext().getId()), assessment.getNextTransportDays(), edges);
        }
        int shipments = 0;
        Set<String> included = new HashSet<>();
        for (Occupancy o : blocks.values()) {
            if (!o.active) continue;
            // Calendar scoring must use the same finite rental/transit window as the feasibility
            // evaluator. A RETURNING order is not a booking until the end of the entire horizon.
            if (add(byDevice, o.equipmentId, o.effectiveStart, o.effectiveEnd, start, end)) {
                shipments += "SELF".equalsIgnoreCase(o.pickupMethod) ? 0 : 2;
                included.add(o.key);
            }
        }
        for (DirectEdge edge : edges) {
            Occupancy from=blocks.get(edge.from),to=blocks.get(edge.to);
            if (included.contains(edge.from) && included.contains(edge.to)) {
                int replacedWarehouseLegs = ("SELF".equalsIgnoreCase(from.pickupMethod) ? 0 : 1)
                        + ("SELF".equalsIgnoreCase(to.pickupMethod) ? 0 : 1);
                // A direct handoff is one real transport leg.  EXPRESS/EXPRESS saves one,
                // SELF/EXPRESS is neutral, and SELF/SELF adds the one shipment it really needs.
                shipments += 1 - replacedWarehouseLegs;
            }
            // The actual transport is still only edge.transitDays (and Assessment transportDays).
            // The full confirmed/accepted handoff gap is reserved: no third rental can reuse it.
            // Include this reservation even when the physical source order has already completed.
            if (from.active || to.active) add(byDevice,from.equipmentId,from.rentEnd.plusDays(1),
                    to.rentStart.minusDays(1),start,end);
        }
        ConsolidationMetrics result = new ConsolidationMetrics();
        result.setShipmentCount(Math.max(0,shipments));
        for (List<Interval> intervals : byDevice.values()) {
            intervals.sort(Comparator.comparing(i -> i.start));
            List<Interval> merged = new ArrayList<>();
            for (Interval i : intervals) {
                if (merged.isEmpty() || i.start.isAfter(merged.get(merged.size()-1).end.plusDays(1))) merged.add(new Interval(i.start,i.end));
                else merged.get(merged.size()-1).end = later(merged.get(merged.size()-1).end,i.end);
            }
            if (!merged.isEmpty()) result.setOccupiedDeviceCount(result.getOccupiedDeviceCount()+1);
            result.setInternalGapCount(result.getInternalGapCount()+Math.max(0,merged.size()-1));
            LocalDate cursor = start;
            for (Interval i : merged) {
                idle(result,ChronoUnit.DAYS.between(cursor,i.start));
                cursor = i.end.plusDays(1);
            }
            idle(result,ChronoUnit.DAYS.between(cursor,end.plusDays(1)));
        }
        return result;
    }
    private static Map<String, Occupancy> blocks(EquipmentRecommendationService.CategorySnapshot snapshot,
                                                 EquipmentRecommendationRequest request, Long target) {
        Map<String, Occupancy> result = new LinkedHashMap<>();
        String editedPickup = null;
        RentalOrder editedOrder = null;
        for (RentalOrder o : snapshot.getOrders()) {
            if (Objects.equals(o.getId(),request.getExcludeOrderId())) { editedPickup = o.getPickupMethod(); editedOrder = o; }
            if (o.getStartDate() == null || o.getEndDate() == null || Boolean.TRUE.equals(o.getDeleteStatus())
                    || "CANCELLED".equalsIgnoreCase(o.getStatus())
                    || (target != null && Objects.equals(o.getId(),request.getExcludeOrderId()))) continue;
            Occupancy block = new Occupancy(orderKey(o.getId()),o.getEquipmentId(),o.getStartDate(),o.getEndDate(),
                    days(o.getSendEstimateDays()),days(o.getReturnEstimateDays()),o.getPickupMethod());
            block.active = active(o); block.order = o;
            result.put(block.key,block);
        }
        if (request.getTemporaryOccupancies() != null) {
            int temporaryIndex = 0;
            for (EquipmentRecommendationRequest.TemporaryOccupancyDTO t : request.getTemporaryOccupancies()) {
                if (t == null || !OrderStatusRules.occupiesSchedule(t.getStatus())
                        || t.getStartDate() == null || t.getEndDate() == null) continue;
                String key = temporaryKey(t.getKey());
                if (t.getKey()==null || result.containsKey(key)) key += "#" + (temporaryIndex++);
                Occupancy block = new Occupancy(key,t.getEquipmentId(),t.getStartDate(),t.getEndDate(),
                        days(t.getSendEstimateDays()),days(t.getReturnEstimateDays()),null);
                result.put(block.key,block);
            }
        }
        if (target != null) {
            String key = request.getExcludeOrderId() == null ? "DRAFT" : orderKey(request.getExcludeOrderId());
            Occupancy block = new Occupancy(key,target,request.getStartDate(),request.getEndDate(),
                    days(request.getSendEstimateDays()),days(request.getReturnEstimateDays()),
                    request.getPickupMethod() == null ? editedPickup : request.getPickupMethod());
            if (editedOrder != null && Objects.equals(target,editedOrder.getEquipmentId())) block.order = editedOrder;
            result.put(key,block);
        }
        return result;
    }

    private static List<DirectEdge> applyExistingEdges(EquipmentRecommendationService.CategorySnapshot snapshot,
                                                       Map<String, Occupancy> blocks) {
        List<DirectEdge> edges = new ArrayList<>();
        // Executed physical handoffs take precedence over still-planned records.
        for (RentalOrder order : snapshot.getOrders()) if (order.getDirectShipToOrderId() != null)
            applyDirect(blocks,orderKey(order.getId()),orderKey(order.getDirectShipToOrderId()),2,edges);
        for (EquipmentDirectShipPlan plan : snapshot.getPlans()) {
            if (plan == null || (plan.getStatus()!=null && !"PLANNED".equalsIgnoreCase(plan.getStatus())
                    && !"EXECUTED".equalsIgnoreCase(plan.getStatus()))) continue;
            applyDirect(blocks,orderKey(plan.getFromOrderId()),orderKey(plan.getToOrderId()),
                    plan.getMinTransportDays()==null?2:plan.getMinTransportDays(),edges);
        }
        return edges;
    }

    /** Validate actual direct transit separately from the full protected handoff reservation. */
    private static void applyDirect(Map<String,Occupancy> blocks,String fromKey,String toKey,int minimum,
                                    List<DirectEdge> edges) {
        Occupancy from = blocks.get(fromKey), to = blocks.get(toKey);
        if (from == null || to == null || from == to || !Objects.equals(from.equipmentId,to.equipmentId)
                || from.outgoing || to.incoming) return;
        int transit = Math.max(2,Math.max(minimum,Math.max(from.returnDays,to.sendDays)));
        long gap = ChronoUnit.DAYS.between(from.rentEnd,to.rentStart)-1;
        if (gap < transit) return;
        // Intervening rentals/temporaries make a claimed direct edge inapplicable.
        for (Occupancy other : blocks.values()) {
            if (other != from && other != to && other.active && Objects.equals(other.equipmentId,from.equipmentId)
                    && other.rentStart.isAfter(from.rentEnd) && other.rentStart.isBefore(to.rentStart)) return;
        }
        from.effectiveEnd = from.rentEnd.plusDays(transit);
        to.effectiveStart = to.rentStart;
        from.outgoing = true; to.incoming = true;
        edges.add(new DirectEdge(fromKey,toKey,transit));
    }
    private static String orderKey(Long id) { return "O:"+id; }
    private static String temporaryKey(String id) { return "T:"+id; }
    private static class DirectEdge {
        final String from,to; final int transitDays;
        DirectEdge(String from,String to,int transitDays) {this.from=from;this.to=to;this.transitDays=transitDays;}
    }
    private static class Occupancy {
        final String key; final Long equipmentId; final LocalDate rentStart,rentEnd;
        final int sendDays,returnDays; final String pickupMethod;
        LocalDate effectiveStart,effectiveEnd; RentalOrder order;
        boolean active=true,incoming,outgoing;
        Occupancy(String key,Long equipmentId,LocalDate start,LocalDate end,int send,int returns,String pickup) {
            this.key=key;this.equipmentId=equipmentId;this.rentStart=start;this.rentEnd=end;
            this.sendDays=send;this.returnDays=returns;this.pickupMethod=pickup;
            this.effectiveStart=start.minusDays(send);this.effectiveEnd=end.plusDays(returns);
        }
    }

    private static void idle(ConsolidationMetrics m,long length) {
        if (length <= 0) return;
        m.setLongestIdleDays(Math.max(m.getLongestIdleDays(),length));
        long squared = length > 3037000499L ? Long.MAX_VALUE : length*length;
        m.setIdleLengthSquared(Long.MAX_VALUE-m.getIdleLengthSquared() < squared ? Long.MAX_VALUE : m.getIdleLengthSquared()+squared);
    }
    private static boolean add(Map<Long,List<Interval>> map,Long id,LocalDate a,LocalDate b,LocalDate start,LocalDate end) {
        if (!map.containsKey(id) || b.isBefore(start) || a.isAfter(end)) return false;
        map.get(id).add(new Interval(a.isBefore(start)?start:a,b.isAfter(end)?end:b)); return true;
    }
    static boolean active(RentalOrder o) { return o != null && !Boolean.TRUE.equals(o.getDeleteStatus())
            && OrderStatusRules.occupiesSchedule(o.getStatus())
            && o.getStartDate()!=null && o.getEndDate()!=null; }
    static int days(Integer n) { return n == null ? 1 : Math.max(0,n); }
    private static LocalDate later(LocalDate a,LocalDate b) { return a.isAfter(b)?a:b; }
    private static class Interval { LocalDate start,end; Interval(LocalDate a,LocalDate b){start=a;end=b;} }
}
