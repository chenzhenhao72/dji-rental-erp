package com.dji.service;

import com.dji.common.dto.EquipmentRecommendationSelectionDTO;
import com.dji.common.dto.SchedulePlacementDraftDTO;
import com.dji.common.vo.EquipmentRecommendationVO.ConsolidationMetrics;
import com.dji.common.vo.SchedulePlacementPreviewVO;
import com.dji.common.vo.SchedulePlacementPreviewVO.Move;
import com.dji.common.vo.SchedulePlacementPreviewVO.Plan;
import com.dji.entity.Equipment;
import com.dji.entity.EquipmentDirectShipPlan;
import com.dji.entity.RentalOrder;
import com.dji.service.EquipmentRecommendationService.CategorySnapshot;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.springframework.beans.BeanUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Bounded, pure simultaneous placement search. No intermediate assignment is required to be
 * feasible: removing all chosen orders before evaluating the final graph permits dependencies.
 * The caller supplies only movable IDs that passed its scope/accessory/shipment guards.
 */
public class SchedulePlacementPlanner {
    public static final String ALGORITHM_VERSION = "joint-placement-v1";
    public static final String DRAFT_TEMPORARY_KEY = "PLACEMENT_DRAFT";
    private static final long DRAFT_ID = Long.MIN_VALUE;
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules()
            .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
    private final EquipmentRecommendationEvaluator evaluator = new EquipmentRecommendationEvaluator();
    private final ScheduleConsolidationScorer scorer = new ScheduleConsolidationScorer();
    private final EquipmentRecommendationService hashing = new EquipmentRecommendationService(null,null,null,evaluator);
    private final int maxStates;
    private final long maxNanos;

    public SchedulePlacementPlanner() { this(20000,5000); }
    public SchedulePlacementPlanner(int maxStates,long maxMillis) {
        this.maxStates=Math.max(0,maxStates);
        this.maxNanos=Math.max(0,maxMillis)*1000000L;
    }

    public SchedulePlacementPreviewVO preview(SchedulePlacementDraftDTO input,CategorySnapshot snapshot,Set<Long> movableOrderIds) {
        long started=System.nanoTime();
        Context c;
        try { c=context(input,snapshot,movableOrderIds,started,maxNanos); }
        catch(BudgetExhausted e) {
            SchedulePlacementPreviewVO result=new SchedulePlacementPreviewVO();result.setEnabled(true);
            result.setSearchStatus("LIMIT_REACHED");result.setMessage("已达到联合搜索预算，请缩小范围后重试");return result;
        }
        Search search = new Search(c,started);
        // Finish shorter plans first. Enumerating order IDs in increasing order moves every order once.
        for(int depth=1;depth<=3 && !search.limited;depth++) {
            for(Equipment target:c.equipment) {
                enumerate(search,target.getId(),depth,0,new TreeMap<>());
                if(search.limited)break;
            }
        }
        SchedulePlacementPreviewVO result=new SchedulePlacementPreviewVO();
        result.setEnabled(true);result.setApplyEnabled(false);
        result.setEvaluatedStates(search.states);
        result.setSearchStatus(search.limited?"LIMIT_REACHED":"COMPLETE");
        result.setPlan(search.best);
        result.setMessage(search.limited?"已达到联合搜索预算，结果为已搜索范围内的最佳方案":
                search.best==null?"未发现具有整机腾空收益的联合安排":"已找到一组联合安排，提交前将重新校验");
        return result;
    }

    /** Deterministic locked recheck; deliberately never invokes the bounded search. */
    public Plan validatePlan(SchedulePlacementDraftDTO input,CategorySnapshot snapshot,Set<Long> movableOrderIds,Plan submitted) {
        Context c=context(input,snapshot,movableOrderIds,0,Long.MAX_VALUE);
        if(submitted==null || submitted.getMoves()==null || submitted.getMoves().isEmpty() || submitted.getMoves().size()>3)
            throw stale();
        Map<Long,Long> assignments=new TreeMap<>();
        for(Move move:submitted.getMoves()) {
            if(move==null || move.getOrderId()==null || move.getToEquipmentId()==null
                    || assignments.put(move.getOrderId(),move.getToEquipmentId())!=null)throw stale();
        }
        Plan canonical=plan(c,submitted.getEquipmentId(),assignments);
        if(canonical==null || !json(canonical).equals(json(submitted)))throw stale();
        return canonical;
    }

    private void enumerate(Search s,Long draftTarget,int remaining,int start,TreeMap<Long,Long> assignments) {
        if(s.limited)return;
        if(s.states>=maxStates || System.nanoTime()-s.started>=maxNanos){s.limited=true;return;}
        if(remaining==0) {
            s.states++;
            Plan candidate=plan(s.context,draftTarget,assignments);
            if(candidate!=null && (s.best==null || compare(candidate,s.best)<0))s.best=candidate;
            return;
        }
        for(int i=start;i<=s.context.movable.size()-remaining;i++) {
            RentalOrder order=s.context.movable.get(i);
            for(Equipment target:s.context.equipment) {
                if(Objects.equals(target.getId(),order.getEquipmentId()))continue;
                assignments.put(order.getId(),target.getId());
                if(involved(s.context,draftTarget,assignments).size()<=4)
                    enumerate(s,draftTarget,remaining-1,i+1,assignments);
                assignments.remove(order.getId());
                if(s.limited)return;
            }
        }
    }

    private Context context(SchedulePlacementDraftDTO input,CategorySnapshot snapshot,Set<Long> allowed,long started,long budget) {
        if(input==null || snapshot==null || input.getCategoryId()==null
                || !Objects.equals(input.getCategoryId(),snapshot.getCategoryId())
                || input.getExcludeOrderId()!=null || input.getStartDate()==null || input.getEndDate()==null
                || input.getEndDate().isBefore(input.getStartDate())
                || !("SELF".equals(input.getPickupMethod()) || "EXPRESS".equals(input.getPickupMethod()))
                || input.getSendEstimateDays()==null || input.getSendEstimateDays()<0
                || input.getReturnEstimateDays()==null || input.getReturnEstimateDays()<0
                || input.getTemporaryOccupancies()!=null && !input.getTemporaryOccupancies().isEmpty())
            throw new IllegalArgumentException("联合安排仅支持履约方式与物流天数完整的新订单");
        SchedulePlacementDraftDTO draft=new SchedulePlacementDraftDTO();BeanUtils.copyProperties(input,draft);
        if("SELF".equals(draft.getPickupMethod())){draft.setSendEstimateDays(0);draft.setReturnEstimateDays(0);}
        Context c=new Context();c.draft=draft;c.snapshot=snapshot;
        c.allowed=new TreeSet<>(allowed==null?Collections.emptySet():allowed);
        c.equipment=snapshot.getEquipment().stream().filter(e->Objects.equals(e.getCategoryId(),draft.getCategoryId()))
                .filter(e->!Boolean.TRUE.equals(e.getDeleteStatus()) && !"DISABLED".equalsIgnoreCase(e.getStatus())
                        && !"SOLD".equalsIgnoreCase(e.getStatus())
                        && !"BROKEN".equalsIgnoreCase(e.getStatus()) && !"MAINTENANCE".equalsIgnoreCase(e.getStatus()))
                .sorted(Comparator.comparing(Equipment::getId)).collect(Collectors.toList());
        for(Equipment e:c.equipment)c.devices.put(e.getId(),e);
        Set<Long> protectedIds=new HashSet<>();
        for(EquipmentDirectShipPlan p:snapshot.getPlans())if(protectedPlan(p)) {
            protectedIds.add(p.getFromOrderId());protectedIds.add(p.getToOrderId());
        }
        for(RentalOrder o:snapshot.getOrders()) {
            c.orders.put(o.getId(),o);
            if(o.getDirectShipToOrderId()!=null){protectedIds.add(o.getId());protectedIds.add(o.getDirectShipToOrderId());}
        }
        c.movable=snapshot.getOrders().stream().filter(o->c.allowed.contains(o.getId()))
                .filter(o->ScheduleConsolidationScorer.active(o) && "CONFIRMED".equals(o.getStatus())
                        && !o.getEndDate().isBefore(snapshot.getToday()) && o.getSendTime()==null
                        && (o.getTrackingNoSend()==null || o.getTrackingNoSend().trim().isEmpty())
                        && c.devices.containsKey(o.getEquipmentId()) && !protectedIds.contains(o.getId()))
                .sorted(Comparator.comparing(RentalOrder::getId)).collect(Collectors.toList());
        c.movableIds=c.movable.stream().map(RentalOrder::getId).collect(Collectors.toSet());
        c.end=scorer.evaluationEnd(snapshot,draft);
        c.basis=hash(ALGORITHM_VERSION+"|"+hashing.basisHash(snapshot,draft)+"|"+json(c.allowed));
        // The comparator chooses the best ordinary placement, never category occupancy without draft.
        for(Equipment e:c.equipment) {
            if(budget!=Long.MAX_VALUE && System.nanoTime()-started>=budget)throw new BudgetExhausted();
            // Ordinary placement assesses only the inserted draft. A pre-existing, remote
            // conflict on this machine must not erase an otherwise available direct slot.
            FinalGraph graph=graph(c,e.getId(),Collections.emptyMap(),true);
            if(graph==null)continue;
            ConsolidationMetrics metrics=scorer.score(graph.snapshot,draft,null,null,c.end);
            if(c.baseline==null || ScheduleConsolidationScorer.compare(metrics,c.baseline)<0) {
                c.baseline=metrics;c.baselineGraph=graph;
            }
        }
        if(budget!=Long.MAX_VALUE && System.nanoTime()-started>=budget)throw new BudgetExhausted();
        return c;
    }

    private Plan plan(Context c,Long draftTarget,Map<Long,Long> assignments) {
        if(!c.devices.containsKey(draftTarget) || assignments.isEmpty() || assignments.size()>3)return null;
        Set<Long> involved=involved(c,draftTarget,assignments);
        if(involved.size()>4 || !connected(c,draftTarget,assignments))return null;
        for(Map.Entry<Long,Long> move:assignments.entrySet()) {
            RentalOrder old=c.orders.get(move.getKey());
            if(old==null || !c.movableIds.contains(move.getKey()) || !c.devices.containsKey(move.getValue())
                    || Objects.equals(old.getEquipmentId(),move.getValue()))return null;
        }
        FinalGraph graph=graph(c,draftTarget,assignments);
        if(graph==null)return null;
        ConsolidationMetrics after=scorer.score(graph.snapshot,c.draft,null,null,c.end);
        if(c.baseline!=null && after.getOccupiedDeviceCount()>=c.baseline.getOccupiedDeviceCount())return null;
        Plan result=new Plan();Equipment target=c.devices.get(draftTarget);
        result.setAlgorithmVersion(ALGORITHM_VERSION);result.setEquipmentId(draftTarget);
        result.setEquipmentName(target.getName());result.setEquipmentSn(target.getSn());
        result.setBefore(c.baseline);result.setAfter(after);
        result.setEvaluationStart(c.snapshot.getToday());result.setEvaluationEnd(c.end);
        result.setDraftSelection(selection(draftTarget,graph.assessments.get(DRAFT_ID)));
        result.setDirectShipmentRequired(direct(result.getDraftSelection()));
        for(Map.Entry<Long,Long> assignment:assignments.entrySet()) {
            RentalOrder old=c.orders.get(assignment.getKey());Equipment from=c.devices.get(old.getEquipmentId()),to=c.devices.get(assignment.getValue());
            Move move=new Move();move.setOrderId(old.getId());move.setOrderNo(old.getOrderNo());
            move.setFromEquipmentId(from.getId());move.setFromEquipmentName(from.getName());
            move.setToEquipmentId(to.getId());move.setToEquipmentName(to.getName());move.setToEquipmentSn(to.getSn());
            move.setStartDate(old.getStartDate());move.setEndDate(old.getEndDate());
            move.setSelection(selection(to.getId(),graph.assessments.get(old.getId())));
            result.setDirectShipmentRequired(result.isDirectShipmentRequired() || direct(move.getSelection()));
            result.getMoves().add(move);
        }
        // An entire future machine is free only when scoring its full horizon is now empty.
        CategorySnapshot before=c.baselineGraph==null?c.snapshot:c.baselineGraph.snapshot;
        for(Equipment e:c.equipment)if(occupied(before,c,e) && !occupied(graph.snapshot,c,e))result.getFreedEquipmentIds().add(e.getId());
        result.setVersion(hash(c.basis+"|"+json(result)));
        return result;
    }

    private FinalGraph graph(Context c,Long draftTarget,Map<Long,Long> assignments) {
        return graph(c,draftTarget,assignments,false);
    }

    private FinalGraph graph(Context c,Long draftTarget,Map<Long,Long> assignments,boolean ordinaryBaseline) {
        List<RentalOrder> orders=new ArrayList<>();
        for(RentalOrder source:c.snapshot.getOrders()) {
            RentalOrder order=new RentalOrder();BeanUtils.copyProperties(source,order);
            if(assignments.containsKey(order.getId()))order.setEquipmentId(assignments.get(order.getId()));
            orders.add(order);
        }
        RentalOrder draft=new RentalOrder();draft.setId(DRAFT_ID);draft.setEquipmentId(draftTarget);
        draft.setStatus("CONFIRMED");draft.setPickupMethod(c.draft.getPickupMethod());
        draft.setStartDate(c.draft.getStartDate());draft.setEndDate(c.draft.getEndDate());
        draft.setSendEstimateDays(c.draft.getSendEstimateDays());draft.setReturnEstimateDays(c.draft.getReturnEstimateDays());orders.add(draft);
        Set<Long> affected=involved(c,draftTarget,assignments),changed=new HashSet<>(assignments.keySet());changed.add(DRAFT_ID);
        Map<Long,Long> protectedEdges=new HashMap<>();
        for(EquipmentDirectShipPlan p:c.snapshot.getPlans())if(protectedPlan(p))protectedEdges.put(p.getFromOrderId(),p.getToOrderId());
        for(RentalOrder o:orders)if(o.getDirectShipToOrderId()!=null)protectedEdges.put(o.getId(),o.getDirectShipToOrderId());
        if(!ordinaryBaseline && !protectedEdgesValid(orders,c.snapshot.getPlans(),affected))return null;
        FinalGraph graph=new FinalGraph();List<EquipmentDirectShipPlan> plans=new ArrayList<>(c.snapshot.getPlans());
        for(RentalOrder order:orders) {
            if(ordinaryBaseline && !Objects.equals(order.getId(),DRAFT_ID))continue;
            if(!affected.contains(order.getEquipmentId()) || !ScheduleConsolidationScorer.active(order))continue;
            EquipmentRecommendationEvaluator.Request request=new EquipmentRecommendationEvaluator.Request();
            request.setPickupMethod(order.getPickupMethod());request.setStartDate(order.getStartDate());request.setEndDate(order.getEndDate());
            request.setSendEstimateDays(order.getSendEstimateDays());request.setReturnEstimateDays(order.getReturnEstimateDays());
            request.setExcludeOrderId(order.getId());request.setProtectedDirectShipEdges(protectedEdges);
            request.setInitialDispatchCompleted(order.getSendTime()!=null || order.getTrackingNoSend()!=null && !order.getTrackingNoSend().trim().isEmpty()
                    || Arrays.asList("SHIPPED","DELIVERED","RETURNING").contains(order.getStatus()));
            EquipmentRecommendationEvaluator.Assessment a=evaluator.evaluate(c.devices.get(order.getEquipmentId()),orders,request,c.snapshot.getToday());
            if(!a.isEligible())return null;
            graph.assessments.put(order.getId(),a);
            // Unchanged neighbours cannot acquire an unrepresented mandatory edge as a side effect.
            if(a.isPreviousDirectShipMandatory() && !represented(changed,protectedEdges,a.getPrevious(),order))return null;
            if(a.isNextDirectShipMandatory() && !represented(changed,protectedEdges,order,a.getNext()))return null;
            if(changed.contains(order.getId())) {
                if(a.isPreviousDirectShipRequired())addEdge(plans,order.getEquipmentId(),a.getPrevious(),order,a.getPreviousTransportDays());
                if(a.isNextDirectShipRequired())addEdge(plans,order.getEquipmentId(),order,a.getNext(),a.getNextTransportDays());
            }
        }
        graph.snapshot=new CategorySnapshot(c.snapshot.getCategoryId(),c.snapshot.getEquipment(),orders,plans,c.snapshot.getToday());
        return graph;
    }

    private static boolean protectedEdgesValid(List<RentalOrder> orders,List<EquipmentDirectShipPlan> plans,Set<Long> affected) {
        Map<Long,RentalOrder> byId=orders.stream().collect(Collectors.toMap(RentalOrder::getId,o->o));
        for(EquipmentDirectShipPlan plan:plans) {
            if(!protectedPlan(plan))continue;
            RentalOrder from=byId.get(plan.getFromOrderId()),to=byId.get(plan.getToOrderId());
            if(from==null || to==null) {
                if(affected.contains(plan.getEquipmentId()))return false;
                continue;
            }
            if(!affected.contains(from.getEquipmentId()) && !affected.contains(to.getEquipmentId()))continue;
            if(!Objects.equals(from.getEquipmentId(),to.getEquipmentId()) || from.getEndDate()==null || to.getStartDate()==null
                    || "SELF".equalsIgnoreCase(from.getPickupMethod()) || "SELF".equalsIgnoreCase(to.getPickupMethod()))return false;
            int minimum=Math.max(2,Math.max(plan.getMinTransportDays()==null?2:plan.getMinTransportDays(),
                    Math.max(ScheduleConsolidationScorer.days(from.getReturnEstimateDays()),ScheduleConsolidationScorer.days(to.getSendEstimateDays()))));
            if(java.time.temporal.ChronoUnit.DAYS.between(from.getEndDate(),to.getStartDate())-1<minimum)return false;
        }
        return true;
    }
    private static boolean represented(Set<Long> changed,Map<Long,Long> existing,RentalOrder from,RentalOrder to) {
        return from!=null && to!=null && (changed.contains(from.getId()) || changed.contains(to.getId())
                || Objects.equals(existing.get(from.getId()),to.getId()));
    }
    private static void addEdge(List<EquipmentDirectShipPlan> plans,Long equipment,RentalOrder from,RentalOrder to,int days) {
        if(from==null || to==null)return;
        if(plans.stream().anyMatch(p->protectedPlan(p) && Objects.equals(p.getFromOrderId(),from.getId()) && Objects.equals(p.getToOrderId(),to.getId())))return;
        EquipmentDirectShipPlan p=new EquipmentDirectShipPlan();p.setEquipmentId(equipment);p.setFromOrderId(from.getId());p.setToOrderId(to.getId());
        p.setStatus("PLANNED");p.setMinTransportDays(Math.max(2,days));plans.add(p);
    }
    private boolean occupied(CategorySnapshot snapshot,Context c,Equipment equipment) {
        CategorySnapshot single=new CategorySnapshot(snapshot.getCategoryId(),Collections.singletonList(equipment),snapshot.getOrders(),snapshot.getPlans(),snapshot.getToday());
        return scorer.score(single,c.draft,null,null,c.end).getOccupiedDeviceCount()>0;
    }
    private static EquipmentRecommendationSelectionDTO selection(Long equipment,EquipmentRecommendationEvaluator.Assessment a) {
        EquipmentRecommendationSelectionDTO s=new EquipmentRecommendationSelectionDTO();s.setEquipmentId(equipment);
        if(a.getPrevious()!=null) { if(Objects.equals(a.getPrevious().getId(),DRAFT_ID))s.setPreviousTemporaryKey(DRAFT_TEMPORARY_KEY);else s.setPreviousOrderId(a.getPrevious().getId()); }
        if(a.getNext()!=null) { if(Objects.equals(a.getNext().getId(),DRAFT_ID))s.setNextTemporaryKey(DRAFT_TEMPORARY_KEY);else s.setNextOrderId(a.getNext().getId()); }
        s.setPreviousDirectShip(a.isPreviousDirectShipRequired());s.setNextDirectShip(a.isNextDirectShipRequired());
        s.setPreviousTransportDays(a.getPreviousTransportDays());s.setNextTransportDays(a.getNextTransportDays());return s;
    }
    private static boolean direct(EquipmentRecommendationSelectionDTO s){return Boolean.TRUE.equals(s.getPreviousDirectShip()) || Boolean.TRUE.equals(s.getNextDirectShip());}
    private static boolean protectedPlan(EquipmentDirectShipPlan p){return p!=null && (p.getStatus()==null || "PLANNED".equalsIgnoreCase(p.getStatus()) || "EXECUTED".equalsIgnoreCase(p.getStatus()));}
    private static Set<Long> involved(Context c,Long target,Map<Long,Long> moves){Set<Long> result=new HashSet<>();result.add(target);for(Map.Entry<Long,Long> move:moves.entrySet()){RentalOrder o=c.orders.get(move.getKey());if(o!=null)result.add(o.getEquipmentId());result.add(move.getValue());}return result;}
    private static boolean connected(Context c,Long target,Map<Long,Long> moves){Set<Long> reached=new HashSet<>();reached.add(target);boolean expanded;do{expanded=false;for(Map.Entry<Long,Long> move:moves.entrySet()){RentalOrder o=c.orders.get(move.getKey());if(o==null)return false;Long from=o.getEquipmentId(),to=move.getValue();if(reached.contains(from)||reached.contains(to)){expanded|=reached.add(from);expanded|=reached.add(to);}}}while(expanded);return reached.containsAll(involved(c,target,moves));}
    private static int compare(Plan a,Plan b){int n=ScheduleConsolidationScorer.compare(a.getAfter(),b.getAfter());if(n==0)n=Integer.compare(a.getMoves().size(),b.getMoves().size());if(n==0)n=a.getEquipmentId().compareTo(b.getEquipmentId());for(int i=0;n==0 && i<a.getMoves().size();i++){n=a.getMoves().get(i).getOrderId().compareTo(b.getMoves().get(i).getOrderId());if(n==0)n=a.getMoves().get(i).getToEquipmentId().compareTo(b.getMoves().get(i).getToEquipmentId());}return n;}
    private static IllegalArgumentException stale(){return new IllegalArgumentException("联合方案已变化，请重新预览");}
    private static String json(Object value){try{return MAPPER.writeValueAsString(value);}catch(Exception e){throw new IllegalStateException(e);}}
    private static String hash(String value){try{byte[] bytes=MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));StringBuilder b=new StringBuilder();for(byte v:bytes)b.append(String.format("%02x",v&255));return b.toString();}catch(Exception e){throw new IllegalStateException(e);}}
    private static class Context {SchedulePlacementDraftDTO draft;CategorySnapshot snapshot;List<Equipment> equipment;List<RentalOrder> movable;Set<Long> movableIds,allowed;Map<Long,RentalOrder> orders=new HashMap<>();Map<Long,Equipment> devices=new HashMap<>();LocalDate end;String basis;ConsolidationMetrics baseline;FinalGraph baselineGraph;}
    private static class FinalGraph {CategorySnapshot snapshot;Map<Long,EquipmentRecommendationEvaluator.Assessment> assessments=new HashMap<>();}
    private static class BudgetExhausted extends RuntimeException { }
    private static class Search {final Context context;final long started;int states;boolean limited;Plan best;Search(Context c,long started){context=c;this.started=started;}}
}
