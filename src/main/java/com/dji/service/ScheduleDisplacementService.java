package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.dji.common.dto.*;
import com.dji.common.vo.EquipmentRecommendationVO;
import com.dji.entity.*;
import com.dji.repository.*;
import com.dji.security.DataScope;
import com.dji.security.SecurityUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.util.StringUtils;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

/** Independent one-order displacement. A draft is simulation input, never a reservation. */
@Service @RequiredArgsConstructor
public class ScheduleDisplacementService {
 private final EquipmentRecommendationService recommendations;
 private final EquipmentRepository equipmentRepository;
 private final RentalOrderRepository orderRepository;
 private final ScheduleMoveGuard guard;
 private final EquipmentDirectShipPlanService directPlans;
 private final ScheduleOptimizationSuggestionRepository suggestions;
 private final ScheduleOptimizationAuditRepository audits;
 private final ScheduleOptimizationService optimization;
 private final ObjectMapper json;
 @Value("${schedule.optimization.displacement-preview-enabled:false}") private boolean previewEnabled;
 @Value("${schedule.optimization.displacement-apply-enabled:false}") private boolean applyEnabled;

 public List<Map<String,Object>> discover(EquipmentRecommendationRequest draft) {
  if(!previewEnabled || draft==null || draft.getExcludeOrderId()!=null || !SecurityUtils.hasPermission("rental-order:update"))return Collections.emptyList();
  return discover(draft,recommendations.loadSnapshot(draft.getCategoryId()));
 }
 private List<Map<String,Object>> discover(EquipmentRecommendationRequest draft,EquipmentRecommendationService.CategorySnapshot snapshot) {
  if(draft.getExcludeOrderId()!=null)throw new IllegalArgumentException("腾位只用于新建订单草稿");
  EquipmentRecommendationVO base=recommendations.recommend(draft,snapshot);
  Set<Long> available=base.getCandidates().stream().map(EquipmentRecommendationVO.Candidate::getEquipmentId).collect(Collectors.toSet());
  List<Map<String,Object>> plans=new ArrayList<>();
  List<RentalOrder> ordered=new ArrayList<>(snapshot.getOrders());ordered.sort(Comparator.comparing(RentalOrder::getId));
  for(RentalOrder order:ordered){
   if(available.contains(order.getEquipmentId()) || !DataScope.canViewOrder(order) || guard.reason(order,draft.getCategoryId(),false)!=null)continue;
   EquipmentRecommendationRequest move=request(order,draft.getCategoryId());move.setTemporaryOccupancies(draft.getTemporaryOccupancies());
   EquipmentRecommendationVO moveResult=recommendations.recommend(move,snapshot);
   for(EquipmentRecommendationVO.Candidate candidate:moveResult.getCandidates()){
    if(Objects.equals(candidate.getEquipmentId(),order.getEquipmentId()) || !candidate.isEligible() || !scope(candidate,snapshot))continue;
    RentalOrder moved=copy(order,candidate.getEquipmentId());
    List<RentalOrder> modified=new ArrayList<>(snapshot.getOrders());modified.removeIf(o->Objects.equals(o.getId(),order.getId()));modified.add(moved);
    List<EquipmentDirectShipPlan> planned=new ArrayList<>(snapshot.getPlans());
    addEdges(planned,moved,candidate);
    EquipmentRecommendationService.CategorySnapshot after=new EquipmentRecommendationService.CategorySnapshot(snapshot.getCategoryId(),snapshot.getEquipment(),modified,planned,snapshot.getToday());
    EquipmentRecommendationVO afterResult=recommendations.recommend(draft,after);
    EquipmentRecommendationVO.Candidate space=afterResult.getCandidates().stream().filter(c->Objects.equals(c.getEquipmentId(),order.getEquipmentId())).findFirst().orElse(null);
    if(space==null || !scope(space,after))continue;
    Map<String,Object> plan=new LinkedHashMap<>();
    plan.put("orderId",order.getId());plan.put("orderNo",order.getOrderNo());plan.put("fromEquipmentId",order.getEquipmentId());
    plan.put("fromEquipmentName",name(snapshot,order.getEquipmentId()));plan.put("toEquipmentId",candidate.getEquipmentId());
    plan.put("toEquipmentName",candidate.getEquipmentName());plan.put("freedEquipmentId",order.getEquipmentId());
    plan.put("basisHash",recommendations.basisHash(snapshot,draft));plan.put("selection",candidate);
    plan.put("draftSelection",space);plan.put("reason","独立移动一张未发货订单后可放入当前草稿；不预占设备，保存新订单仍需复核");
    plans.add(plan);if(plans.size()>=4)return plans;
   }
  }
  return plans;
 }
 public Map<String,Object> preview(ScheduleDisplacementDTO request){
  if(!previewEnabled)throw new IllegalStateException("腾位预览尚未开放");
  EquipmentRecommendationService.CategorySnapshot snapshot=recommendations.loadSnapshot(request.getDraft().getCategoryId());
  Map<String,Object> plan=select(request,snapshot);
  RentalOrder order=snapshot.getOrders().stream().filter(o->Objects.equals(o.getId(),request.getOrderId())).findFirst().orElseThrow(()->new IllegalArgumentException("订单已变化"));
  Map<String,Object> result=new LinkedHashMap<>();result.put("plan",plan);result.put("before",image(order));
  RentalOrder after=copy(order,request.getToEquipmentId());after.setEquipmentName(String.valueOf(plan.get("toEquipmentName")));
  result.put("after",image(after));result.put("applyEnabled",applyEnabled);
  result.put("warning","本次只移动既有订单，不创建或预订新订单；放弃新建时已确认的挪单仍保留。涉及直发请先确认租客交接条件。");return result;
 }
 @Transactional(isolation=Isolation.READ_COMMITTED)
 public Map<String,Object> apply(ScheduleDisplacementDTO request){
  if(!applyEnabled || !previewEnabled)throw new IllegalStateException("腾位目前仅供预览，尚未开放采用");
  if(!Boolean.TRUE.equals(request.getConfirmed()) || !StringUtils.hasText(request.getIdempotencyKey()) || request.getIdempotencyKey().length()>80)throw new IllegalArgumentException("请确认调整并提供有效幂等键");
  RentalOrder pre=orderRepository.findById(request.getOrderId());requireVisible(pre);
  String key="DISPLACEMENT:"+request.getOrderId()+":"+request.getToEquipmentId();
  EquipmentRecommendationService.CategorySnapshot initial=recommendations.loadSnapshot(request.getDraft().getCategoryId());
  // Lock category devices before orders; all existing create/change paths serialize on these devices.
  List<Long> ids=initial.getEquipment().stream().map(Equipment::getId).sorted().collect(Collectors.toList());
  for(Long id:ids)if(equipmentRepository.findByIdForUpdate(id)==null)throw new IllegalArgumentException("设备已变化，请刷新");
  RentalOrder order=orderRepository.findByIdForUpdate(request.getOrderId());requireVisible(order);
  ScheduleOptimizationSuggestion prior=suggestions.findVersion(key,request.getBasisHash());
  if(prior!=null && audits.findAppliedIdempotency(prior.getId(),request.getIdempotencyKey())!=null){Map<String,Object> result=new LinkedHashMap<>();result.put("status",prior.getStatus());result.put("replayed",true);return result;}
  EquipmentRecommendationService.CategorySnapshot fresh=recommendations.loadSnapshot(request.getDraft().getCategoryId());
  Map<String,Object> plan=select(request,fresh);
  Equipment target=equipmentRepository.findByIdForUpdate(request.getToEquipmentId());
  if(target==null || !Objects.equals(target.getCategoryId(),request.getDraft().getCategoryId()))throw new IllegalArgumentException("目标机型已变化");
  guard.require(order,target.getCategoryId());
  EquipmentRecommendationVO.Candidate candidate=(EquipmentRecommendationVO.Candidate)plan.get("selection");
  if(!scope(candidate,fresh))throw new IllegalArgumentException("无权操作关联订单");
  RentalOrder moved=copy(order,target.getId());moved.setEquipmentSn(target.getSn());moved.setEquipmentName(target.getName());
  moved.setRecommendationTemporaryOccupancies(request.getDraft().getTemporaryOccupancies());
  EquipmentRecommendationEvaluator.Assessment assessment=recommendations.validateSelection(moved,selection(candidate));
  Map<String,Object> before=image(order);
  int updated=orderRepository.update(null,new LambdaUpdateWrapper<RentalOrder>().eq(RentalOrder::getId,order.getId()).eq(RentalOrder::getEquipmentId,order.getEquipmentId())
   .eq(RentalOrder::getStatus,"CONFIRMED").isNull(RentalOrder::getSendTime).eq(RentalOrder::getDeleteStatus,false)
   .set(RentalOrder::getEquipmentId,target.getId()).set(RentalOrder::getEquipmentName,target.getName()).set(RentalOrder::getEquipmentSn,target.getSn()));
  if(updated!=1)throw new IllegalStateException("订单已变化，本次调整未写入");
  directPlans.replacePlannedEdges(moved,assessment);
  ScheduleOptimizationSuggestion record=prior!=null && "ROLLED_BACK".equals(prior.getStatus())?prior:new ScheduleOptimizationSuggestion();record.setSuggestionKey(key);record.setBasisHash(request.getBasisHash());record.setSuggestionType("DISPLACEMENT");record.setStatus("APPLIED");record.setRentalOrderId(order.getId());record.setCurrentEquipmentId(order.getEquipmentId());record.setRecommendedEquipmentId(target.getId());record.setReason("运营确认单订单腾位；草稿不预占");record.setScanRunId(UUID.randomUUID().toString());record.setDetectedAt(LocalDateTime.now(ZoneId.of("Asia/Shanghai")));record.setLastSeenAt(record.getDetectedAt());record.setAppliedAt(LocalDateTime.now(ZoneId.of("Asia/Shanghai")));record.setHandledBy(SecurityUtils.getCurrentUserId());record.setDeleteStatus(false);if(record.getId()==null)suggestions.insert(record);else suggestions.updateById(record);
  ScheduleOptimizationAudit audit=new ScheduleOptimizationAudit();audit.setSuggestionId(record.getId());audit.setAction("APPLY");audit.setRentalOrderId(order.getId());audit.setBeforeJson(write(before));audit.setAfterJson(write(image(moved)));audit.setIdempotencyKey(request.getIdempotencyKey());audit.setDeleteStatus(false);audits.insert(audit);
  optimization.invalidateRelatedEquipment(new LinkedHashSet<>(ids),record.getId());
  Map<String,Object> result=new LinkedHashMap<>();result.put("status","APPLIED");result.put("before",before);result.put("after",image(moved));return result;
 }
 private Map<String,Object> select(ScheduleDisplacementDTO r,EquipmentRecommendationService.CategorySnapshot snapshot){
  if(!Objects.equals(r.getBasisHash(),recommendations.basisHash(snapshot,r.getDraft())))throw new IllegalArgumentException("草稿或机型排期已变化，请刷新腾位方案");
  return discover(r.getDraft(),snapshot).stream().filter(p->Objects.equals(p.get("orderId"),r.getOrderId())&&Objects.equals(p.get("toEquipmentId"),r.getToEquipmentId())).findFirst().orElseThrow(()->new IllegalArgumentException("腾位条件已变化或无权操作，请刷新"));
 }
 private static boolean scope(EquipmentRecommendationVO.Candidate c,EquipmentRecommendationService.CategorySnapshot s){
  for(EquipmentRecommendationVO.Neighbor n:Arrays.asList(c.isPreviousDirectShipRequired()?c.getPrevious():null,c.isNextDirectShipRequired()?c.getNext():null)){
   if(n!=null && s.getOrders().stream().filter(o->Objects.equals(o.getId(),n.getOrderId())).noneMatch(DataScope::canViewOrder))return false;
  }return !(c.isPreviousDirectShipRequired()&&c.getPrevious()==null) && !(c.isNextDirectShipRequired()&&c.getNext()==null);
 }
 private static void addEdges(List<EquipmentDirectShipPlan> plans,RentalOrder moved,EquipmentRecommendationVO.Candidate c){
  if(c.isPreviousDirectShipRequired()&&c.getPrevious()!=null)plans.add(edge(moved.getEquipmentId(),c.getPrevious().getOrderId(),moved.getId(),c.getPreviousTransportDays()));
  if(c.isNextDirectShipRequired()&&c.getNext()!=null)plans.add(edge(moved.getEquipmentId(),moved.getId(),c.getNext().getOrderId(),c.getNextTransportDays()));
 }
 private static EquipmentDirectShipPlan edge(Long e,Long from,Long to,int days){EquipmentDirectShipPlan p=new EquipmentDirectShipPlan();p.setEquipmentId(e);p.setFromOrderId(from);p.setToOrderId(to);p.setMinTransportDays(days);p.setStatus("PLANNED");return p;}
 private static EquipmentRecommendationRequest request(RentalOrder o,Long cat){EquipmentRecommendationRequest r=new EquipmentRecommendationRequest();r.setCategoryId(cat);r.setExcludeOrderId(o.getId());r.setStartDate(o.getStartDate());r.setEndDate(o.getEndDate());r.setSendEstimateDays(o.getSendEstimateDays());r.setReturnEstimateDays(o.getReturnEstimateDays());r.setPickupMethod(o.getPickupMethod());return r;}
 private static EquipmentRecommendationSelectionDTO selection(EquipmentRecommendationVO.Candidate c){EquipmentRecommendationSelectionDTO s=new EquipmentRecommendationSelectionDTO();s.setEquipmentId(c.getEquipmentId());s.setPreviousOrderId(c.getPrevious()==null?null:c.getPrevious().getOrderId());s.setNextOrderId(c.getNext()==null?null:c.getNext().getOrderId());s.setPreviousDirectShip(c.isPreviousDirectShipRequired());s.setNextDirectShip(c.isNextDirectShipRequired());s.setPreviousTransportDays(c.getPreviousTransportDays());s.setNextTransportDays(c.getNextTransportDays());s.setPreviousTemporaryKey(c.getPreviousTemporaryKey());s.setNextTemporaryKey(c.getNextTemporaryKey());return s;}
 private static RentalOrder copy(RentalOrder o,Long e){RentalOrder c=new RentalOrder();BeanUtils.copyProperties(o,c);c.setEquipmentId(e);return c;}
 private static String name(EquipmentRecommendationService.CategorySnapshot s,Long id){return s.getEquipment().stream().filter(e->Objects.equals(e.getId(),id)).map(Equipment::getName).findFirst().orElse("");}
 private static Map<String,Object> image(RentalOrder o){Map<String,Object> m=new LinkedHashMap<>();m.put("orderId",o.getId());m.put("orderNo",o.getOrderNo());m.put("equipmentId",o.getEquipmentId());m.put("equipmentName",o.getEquipmentName());m.put("equipmentSn",o.getEquipmentSn());m.put("startDate",o.getStartDate());m.put("endDate",o.getEndDate());m.put("status",o.getStatus());m.put("sendEstimateDays",o.getSendEstimateDays());m.put("returnEstimateDays",o.getReturnEstimateDays());m.put("pickupMethod",o.getPickupMethod());return m;}
 private static void requireVisible(RentalOrder o){if(!DataScope.canViewOrder(o))throw new IllegalArgumentException("订单不存在或无权操作");}
 private String write(Object value){try{return json.writeValueAsString(value);}catch(Exception e){throw new IllegalStateException("审计序列化失败",e);}}
}
