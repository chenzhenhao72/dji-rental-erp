package com.dji.service;

import com.dji.common.dto.EquipmentRecommendationRequest;
import com.dji.common.vo.EquipmentRecommendationVO;
import com.dji.common.vo.EquipmentRecommendationVO.Candidate;
import com.dji.common.vo.EquipmentRecommendationVO.ConsolidationMetrics;
import com.dji.entity.EquipmentDirectShipPlan;
import com.dji.entity.RentalOrder;
import org.springframework.beans.BeanUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/** Pure whole-category greedy selection. Simulation never mutates the original snapshot. */
public final class ScheduleRoundSelector {
    public static final String VERSION = "compatible-round-v1";
    private final EquipmentRecommendationService recommendations;
    private final ScheduleConsolidationScorer scorer = new ScheduleConsolidationScorer();

    public ScheduleRoundSelector(EquipmentRecommendationService recommendations) { this.recommendations= recommendations; }

    public List<Entry> select(EquipmentRecommendationService.CategorySnapshot original, List<Entry> inputs) {
        if (inputs.isEmpty()) return Collections.emptyList();
        List<Entry> remaining = inputs.stream().map(Entry::copy).collect(Collectors.toList());
        LocalDate horizon = original.getToday();
        for (Entry e : remaining) {
            LocalDate end = scorer.evaluationEnd(original,request(e.order,original.getCategoryId()));
            if (end.isAfter(horizon)) horizon=end;
            if(e.decision.getCandidateBasisHash()==null)
                e.decision.setCandidateBasisHash(hash(recommendations.basisHash(original,request(e.order,original.getCategoryId()))
                        +"|"+e.decision.getType()+"|"+e.decision.getOrderId()));
        }
        final LocalDate fixedEnd=horizon;
        List<Choice> selected = new ArrayList<>();
        while(true) {
            EquipmentRecommendationService.CategorySnapshot state = simulate(original,selected);
            List<Choice> candidates = new ArrayList<>();
            for (Entry e : remaining) {
                if (e.decision.getBest()==null) continue;
                EquipmentRecommendationRequest request=request(e.order,original.getCategoryId());
                ConsolidationMetrics before=scorer.score(state,request,null,null,fixedEnd);
                for(Candidate raw : e.decision.getAlternatives()) {
                    Candidate feasible=recommendations.feasibleCandidate(request,state,raw.getEquipmentId());
                    if(feasible==null || !sameEdges(raw,feasible)) continue;
                    Choice choice=new Choice(e,copy(raw));
                    ConsolidationMetrics after=scorer.score(simulate(state,Collections.singletonList(choice)),request,null,null,fixedEnd);
                    if (needsStrictGain(e,request,state,raw.getEquipmentId())
                            && ScheduleConsolidationScorer.compare(after,before)>=0) continue;
                    choice.before=before;choice.after=after;candidates.add(choice);
                }
            }
            if(candidates.isEmpty()) break;
            candidates.sort(ScheduleRoundSelector::compare);
            Choice winner=null;
            for(Choice candidate:candidates) {
                List<Choice> trial=new ArrayList<>(selected);trial.add(candidate);
                if(compatible(original,trial)){winner=candidate;break;}
            }
            if(winner==null)break;
            selected.add(winner);
            remaining.remove(winner.entry);
        }
        List<Entry> results=new ArrayList<>();
        // Conservative alternatives: expose alternatives for at most one order in a category.
        // Therefore every possible user combination is verified, without exponential subset checks.
        boolean alternativeOwner=false;
        for(Choice chosen:selected) {
            ScheduleOptimizationPlanner.Decision decision=chosen.entry.decision;
            List<Candidate> alternatives=new ArrayList<>();alternatives.add(chosen.candidate);
            if(!alternativeOwner) {
                for(Candidate candidate:decision.getAlternatives()) {
                    if(Objects.equals(candidate.getEquipmentId(),chosen.candidate.getEquipmentId()))continue;
                    Choice alternate=new Choice(chosen.entry,copy(candidate));
                    List<Choice> trial=new ArrayList<>(selected);trial.set(trial.indexOf(chosen),alternate);
                    if(!compatible(original,trial)) continue;
                    List<Choice> others=new ArrayList<>(selected);others.remove(chosen);
                    EquipmentRecommendationRequest req=request(chosen.entry.order,original.getCategoryId());
                    if(needsStrictGain(chosen.entry,req,simulate(original,others),candidate.getEquipmentId()) && ScheduleConsolidationScorer.compare(
                            scorer.score(simulate(original,trial),req,null,null,fixedEnd),
                            scorer.score(simulate(original,others),req,null,null,fixedEnd))>=0)continue;
                    alternatives.add(alternate.candidate);
                    if(alternatives.size()==4)break;
                }
                alternativeOwner=alternatives.size()>1;
            }
            decision.setRecommendedEquipmentId(chosen.candidate.getEquipmentId());
            decision.setEquipmentChangeRequired(!Objects.equals(chosen.entry.order.getEquipmentId(),chosen.candidate.getEquipmentId()));
            for(int index=0;index<alternatives.size();index++) {
                alternatives.get(index).setRank(index+1);alternatives.get(index).setAlgorithmBest(index==0);
            }
            decision.setBest(chosen.candidate);decision.setAlternatives(alternatives);results.add(chosen.entry);
        }
        remaining.stream().filter(e->"CONFLICT_RESOLUTION".equals(e.decision.getType()))
                .sorted(Comparator.comparing(e->e.order.getId())).forEach(e->{
                    e.decision.setBest(null);e.decision.setRecommendedEquipmentId(null);e.decision.setEquipmentChangeRequired(false);
                    e.decision.setAlternatives(Collections.emptyList());
                    if(e.decision.getReason()==null || e.decision.getReason().contains("建议更换"))
                        e.decision.setReason("本轮无可独立执行且兼容其他建议的设备，请人工处理冲突");
                    results.add(e);
                });
        List<String> basis=new ArrayList<>();basis.add(VERSION);basis.add("horizon="+fixedEnd);
        for(Entry e:results)basis.add(e.decision.getCandidateBasisHash()+":"+e.order.getId()+":"+e.decision.getRecommendedEquipmentId()
                +":"+e.decision.getAlternatives().stream().map(c->String.valueOf(c.getEquipmentId())).collect(Collectors.joining(",")));
        Collections.sort(basis);String version=hash(String.join("\n",basis));
        for(int i=0;i<results.size();i++){results.get(i).decision.setSelectionVersion(version);results.get(i).decision.setSelectionRank(i+1);}
        return results;
    }

    private boolean needsStrictGain(Entry entry, EquipmentRecommendationRequest request,
            EquipmentRecommendationService.CategorySnapshot state, Long equipmentId) {
        return "CONSOLIDATION".equals(entry.decision.getType())
                || ("DIRECT_SHIP".equals(entry.decision.getType())
                && !recommendations.requiresDirectShipment(request,state,equipmentId));
    }

    /** Every action remains feasible with all the other actions already simulated, including its source removal. */
    private boolean compatible(EquipmentRecommendationService.CategorySnapshot original,List<Choice> choices) {
        for(Choice choice:choices) {
            List<Choice> others=new ArrayList<>(choices);others.remove(choice);
            Candidate feasible=recommendations.feasibleCandidate(request(choice.entry.order,original.getCategoryId()),
                    simulate(original,others),choice.candidate.getEquipmentId());
            if(feasible==null || !sameEdges(choice.candidate,feasible))return false;
        }
        return true;
    }
    /** No action may depend on a newly moved neighbour or silently replace a direct edge. */
    private static boolean sameEdges(Candidate a,Candidate b) {
        return a.isPreviousDirectShipRequired()==b.isPreviousDirectShipRequired()
                && a.isNextDirectShipRequired()==b.isNextDirectShipRequired()
                && (!a.isPreviousDirectShipRequired() || Objects.equals(neighbor(a.getPrevious()),neighbor(b.getPrevious()))
                    && a.getPreviousTransportDays()==b.getPreviousTransportDays())
                && (!a.isNextDirectShipRequired() || Objects.equals(neighbor(a.getNext()),neighbor(b.getNext()))
                    && a.getNextTransportDays()==b.getNextTransportDays());
    }
    private static Long neighbor(EquipmentRecommendationVO.Neighbor n) {return n==null?null:n.getOrderId();}
    private static EquipmentRecommendationService.CategorySnapshot simulate(EquipmentRecommendationService.CategorySnapshot original,List<Choice> choices) {
        List<RentalOrder> orders=new ArrayList<>(original.getOrders());
        List<EquipmentDirectShipPlan> plans=new ArrayList<>(original.getPlans());
        for(Choice choice:choices) {
            RentalOrder moved=new RentalOrder();BeanUtils.copyProperties(choice.entry.order,moved);moved.setEquipmentId(choice.candidate.getEquipmentId());
            orders.removeIf(o->Objects.equals(o.getId(),moved.getId()));orders.add(moved);
            if(choice.candidate.isPreviousDirectShipRequired())addEdge(plans,moved.getEquipmentId(),neighbor(choice.candidate.getPrevious()),moved.getId(),choice.candidate.getPreviousTransportDays());
            if(choice.candidate.isNextDirectShipRequired())addEdge(plans,moved.getEquipmentId(),moved.getId(),neighbor(choice.candidate.getNext()),choice.candidate.getNextTransportDays());
        }
        return new EquipmentRecommendationService.CategorySnapshot(original.getCategoryId(),original.getEquipment(),orders,plans,original.getToday());
    }
    private static void addEdge(List<EquipmentDirectShipPlan> plans,Long equipment,Long from,Long to,int transport) {
        if(from==null || to==null)throw new IllegalStateException("整轮建议存在未解析的直发衔接");
        if(plans.stream().anyMatch(p->Objects.equals(p.getFromOrderId(),from)&&Objects.equals(p.getToOrderId(),to)))return;
        EquipmentDirectShipPlan plan=new EquipmentDirectShipPlan();plan.setEquipmentId(equipment);plan.setFromOrderId(from);plan.setToOrderId(to);
        plan.setMinTransportDays(Math.max(2,transport));plan.setStatus("PLANNED");plans.add(plan);
    }
    private static int compare(Choice a,Choice b) {
        int c=Integer.compare(priority(a.entry.decision.getType()),priority(b.entry.decision.getType()));
        if(c==0)c=Long.compare(gainDevices(b),gainDevices(a));
        if(c==0)c=Long.compare(gainGaps(b),gainGaps(a));
        if(c==0)c=Long.compare(b.after.getIdleLengthSquared()-b.before.getIdleLengthSquared(),a.after.getIdleLengthSquared()-a.before.getIdleLengthSquared());
        if(c==0)c=Long.compare(b.before.getShipmentCount()-b.after.getShipmentCount(),a.before.getShipmentCount()-a.after.getShipmentCount());
        if(c==0)c=a.entry.order.getStartDate().compareTo(b.entry.order.getStartDate());
        if(c==0)c=a.entry.order.getId().compareTo(b.entry.order.getId());
        return c!=0?c:a.candidate.getEquipmentId().compareTo(b.candidate.getEquipmentId());
    }
    private static long gainDevices(Choice c){return c.before.getOccupiedDeviceCount()-c.after.getOccupiedDeviceCount();}
    private static long gainGaps(Choice c){return c.before.getInternalGapCount()-c.after.getInternalGapCount();}
    private static int priority(String type){return "CONFLICT_RESOLUTION".equals(type)?0:"CONSOLIDATION".equals(type)?1:2;}
    public static EquipmentRecommendationRequest request(RentalOrder order,Long category) {
        EquipmentRecommendationRequest r=new EquipmentRecommendationRequest();r.setCategoryId(category);r.setExcludeOrderId(order.getId());
        r.setStartDate(order.getStartDate());r.setEndDate(order.getEndDate());r.setSendEstimateDays(order.getSendEstimateDays());
        r.setReturnEstimateDays(order.getReturnEstimateDays());r.setPickupMethod(order.getPickupMethod());return r;
    }
    private static Candidate copy(Candidate source){Candidate c=new Candidate();BeanUtils.copyProperties(source,c);return c;}
    private static String hash(String value) {
        try{byte[] bytes=MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));StringBuilder b=new StringBuilder();for(byte v:bytes)b.append(String.format("%02x",v&255));return b.toString();}
        catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    public static class Entry {
        private final RentalOrder order;private final ScheduleOptimizationPlanner.Decision decision;
        public Entry(RentalOrder order,ScheduleOptimizationPlanner.Decision decision){this.order=order;this.decision=decision;}
        public RentalOrder getOrder(){return order;}public ScheduleOptimizationPlanner.Decision getDecision(){return decision;}
        private Entry copy(){ScheduleOptimizationPlanner.Decision d=new ScheduleOptimizationPlanner.Decision();BeanUtils.copyProperties(decision,d);
            d.setAlternatives(decision.getAlternatives().stream().map(ScheduleRoundSelector::copy).collect(Collectors.toList()));return new Entry(order,d);}
    }
    private static class Choice {
        final Entry entry;final Candidate candidate;ConsolidationMetrics before,after;
        Choice(Entry entry,Candidate candidate){this.entry=entry;this.candidate=candidate;}
    }
}
