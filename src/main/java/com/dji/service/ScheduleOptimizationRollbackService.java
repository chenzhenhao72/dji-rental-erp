package com.dji.service;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.dji.entity.*;import com.dji.repository.*;import com.dji.security.*;
import com.fasterxml.jackson.databind.*;import lombok.RequiredArgsConstructor;
import org.springframework.beans.BeanUtils;import org.springframework.stereotype.Service;import org.springframework.transaction.annotation.*;
import org.springframework.beans.factory.annotation.Autowired;
import java.util.*;

/** Deliberately fail-closed: added shipments/direct dependencies require manual reconciliation. */
@Service @RequiredArgsConstructor
public class ScheduleOptimizationRollbackService {
 private final ScheduleOptimizationSuggestionRepository suggestions;
 private final ScheduleOptimizationAuditRepository audits;
 private final RentalOrderRepository orders;
 private final EquipmentRepository equipment;
 private final ScheduleMoveGuard guard;
 private final EquipmentRecommendationService recommendations;
 private final ScheduleOptimizationService optimization;
 private final ObjectMapper json;
 @Autowired(required=false) private EquipmentDirectShipPlanRepository directPlanRepository;
 @Autowired(required=false) private EquipmentDirectShipPlanService directPlanService;
 @Autowired(required=false) private ScheduleTwoOrderSwapPlanner swapPlanner;
 @Transactional(isolation=Isolation.READ_COMMITTED)
 public Map<String,Object> rollback(Long id){
  if(!SecurityUtils.hasPermission("rental-order:update"))throw new IllegalArgumentException("缺少订单修改权限");
  ScheduleOptimizationSuggestion pre=suggestions.selectById(id);
  if(pre==null || !DataScope.canViewOrder(orders.findById(pre.getRentalOrderId())))throw new IllegalArgumentException("调整记录不存在或无权操作");
  SortedSet<Long> ids=new TreeSet<>();ids.add(pre.getCurrentEquipmentId());if(pre.getRecommendedEquipmentId()!=null)ids.add(pre.getRecommendedEquipmentId());
  for(Long device:ids)if(equipment.findByIdForUpdate(device)==null)throw new IllegalArgumentException("设备状态已变化，请人工核对");
  ScheduleOptimizationSuggestion s=suggestions.findByIdForUpdate(id);
  if(s==null)throw new IllegalArgumentException("调整记录已变化");
  if("ROLLED_BACK".equals(s.getStatus()))return Collections.singletonMap("status","ROLLED_BACK");
  if(!"APPLIED".equals(s.getStatus()))throw new IllegalArgumentException("该建议尚未执行或已失效");
  RentalOrder current=orders.findByIdForUpdate(s.getRentalOrderId());
  if(!DataScope.canViewOrder(current))throw new IllegalArgumentException("订单范围已变化");
  ScheduleOptimizationAudit audit=audits.findLastApply(id);
  if(audit==null)throw new IllegalArgumentException("缺少执行镜像，请人工核对");
  JsonNode after=read(audit.getAfterJson()),before=read(audit.getBeforeJson());
  if("TWO_ORDER_SWAP".equals(after.path("planKind").asText()))return rollbackSwap(id,s,audit,before,after,ids);
  // Compare both sides after the same JSON round trip: small persisted Long IDs
  // otherwise deserialize as IntNode and falsely fail a type-sensitive comparison.
  JsonNode now=currentImage(current);
  for(String field:Arrays.asList("equipmentId","equipmentName","equipmentSn","startDate","endDate","status","sendEstimateDays","returnEstimateDays","pickupMethod")){
   if(after.has(field) && !Objects.equals(after.get(field),now.get(field)))throw new IllegalArgumentException("订单已被后续修改，停止自动回滚并转人工核对");
  }
  Equipment original=equipment.findByIdForUpdate(before.path("equipmentId").asLong());
  if(original==null)throw new IllegalArgumentException("原设备已不存在");
  guard.require(current,original.getCategoryId());
  RentalOrder restored=new RentalOrder();BeanUtils.copyProperties(current,restored);restored.setEquipmentId(original.getId());restored.setEquipmentName(original.getName());restored.setEquipmentSn(original.getSn());
  // Revalidate the original slot against today's schedule. Never generate new direct plans during rollback.
  recommendations.validateSelection(restored,null);
  int n=orders.update(null,new LambdaUpdateWrapper<RentalOrder>().eq(RentalOrder::getId,current.getId()).eq(RentalOrder::getEquipmentId,current.getEquipmentId())
   .eq(RentalOrder::getStatus,"CONFIRMED").isNull(RentalOrder::getSendTime).set(RentalOrder::getEquipmentId,original.getId()).set(RentalOrder::getEquipmentName,original.getName()).set(RentalOrder::getEquipmentSn,original.getSn()));
  if(n!=1)throw new IllegalArgumentException("订单已变化，回滚未写入");
  s.setStatus("ROLLED_BACK");suggestions.updateById(s);
  ScheduleOptimizationAudit back=new ScheduleOptimizationAudit();back.setSuggestionId(id);back.setRentalOrderId(current.getId());back.setAction("ROLLBACK");back.setBeforeJson(audit.getAfterJson());back.setAfterJson(audit.getBeforeJson());back.setDeleteStatus(false);audits.insert(back);
  optimization.invalidateRelatedEquipment(ids,id);
  return Collections.singletonMap("status","ROLLED_BACK");
 }
 private Map<String,Object> rollbackSwap(Long id,ScheduleOptimizationSuggestion suggestion,ScheduleOptimizationAudit audit,
                                         JsonNode before,JsonNode after,SortedSet<Long> equipmentIds){
  if(directPlanRepository==null || directPlanService==null || swapPlanner==null)
   throw new IllegalArgumentException("双单互换回滚组件未就绪，请人工核对");
  Map<Long,JsonNode> expectedAfter=indexMoves(after.path("moves")), original=indexMoves(before.path("moves"));
  if(expectedAfter.size()!=2 || !expectedAfter.keySet().equals(original.keySet()))throw new IllegalArgumentException("双单互换执行镜像不完整");
  if(!after.path("directShipPlans").isArray()) {
   for(JsonNode move:after.path("moves")) if(move.path("directShipPlanned").asBoolean(false))
    throw new IllegalArgumentException("旧直发审计缺少计划归属，请人工核对");
  }
  Map<Long,JsonNode> ownedPlans=new LinkedHashMap<>();
  for(JsonNode image:after.path("directShipPlans")){
   if(!image.hasNonNull("id") || ownedPlans.put(image.path("id").asLong(),image)!=null)
    throw new IllegalArgumentException("缺少直发计划归属镜像，请人工核对");
  }
  // Lock all known orders before any plan. Linked tenants must remain visible as well.
  SortedSet<Long> orderIds=new TreeSet<>(expectedAfter.keySet()), dependencyIds=new TreeSet<>(orderIds);
  for(JsonNode image:ownedPlans.values()){
   if(!image.hasNonNull("fromOrderId") || !image.hasNonNull("toOrderId"))throw new IllegalArgumentException("直发计划镜像不完整");
   dependencyIds.add(image.path("fromOrderId").asLong());dependencyIds.add(image.path("toOrderId").asLong());
  }
  Map<Long,RentalOrder> locked=new LinkedHashMap<>();
  for(Long orderId:dependencyIds){
   RentalOrder order=orders.findByIdForUpdate(orderId);
   if(order==null || !DataScope.canViewOrder(order))throw new IllegalArgumentException("互换及直发关联订单范围已变化");
   if(!orderIds.contains(orderId))continue;
   JsonNode expected=expectedAfter.get(orderId),now=currentImage(order);
   for(String field:Arrays.asList("equipmentId","equipmentName","equipmentSn","startDate","endDate","status","sendEstimateDays","returnEstimateDays","pickupMethod"))
    if(expected.has(field) && !Objects.equals(expected.get(field),now.get(field)))throw new IllegalArgumentException("互换订单已被后续修改，停止自动回滚并转人工核对");
   locked.put(orderId,order);
  }
  Set<Long> relatedPlanIds=new HashSet<>();
  for(Long orderId:orderIds){
   List<EquipmentDirectShipPlan> plans=directPlanRepository.findProtectedRelatedForUpdate(orderId);
   if(plans==null)continue;
   for(EquipmentDirectShipPlan plan:plans){
    JsonNode expected=ownedPlans.get(plan.getId());
    if(expected==null || !"PLANNED".equals(plan.getStatus()) || plan.getActualizedAt()!=null)
     throw new IllegalArgumentException("直发计划非本组所有或已执行，请人工核对");
    JsonNode now=read(json.valueToTree(plan).toString());
    for(String field:Arrays.asList("id","equipmentId","fromOrderId","toOrderId","minTransportDays","status","actualizedAt","deleteStatus"))
     if(!Objects.equals(expected.get(field),now.get(field)))throw new IllegalArgumentException("本组直发计划已被修改，请人工核对");
    relatedPlanIds.add(plan.getId());
   }
  }
  if(!relatedPlanIds.equals(ownedPlans.keySet()))throw new IllegalArgumentException("本组直发计划已变化，请人工核对");
  EquipmentRecommendationService.CategorySnapshot raw=recommendations.loadSnapshot(
    equipment.findByIdForUpdate(expectedAfter.values().iterator().next().path("equipmentId").asLong()).getCategoryId());
  List<EquipmentDirectShipPlan> retained=raw.getPlans().stream().filter(plan->!relatedPlanIds.contains(plan.getId())).collect(java.util.stream.Collectors.toList());
  EquipmentRecommendationService.CategorySnapshot clean=new EquipmentRecommendationService.CategorySnapshot(raw.getCategoryId(),raw.getEquipment(),raw.getOrders(),retained,raw.getToday());
  if(!swapPlanner.isFeasibleSwap(clean,orderIds,orderIds.iterator().next()+":"+new ArrayList<>(orderIds).get(1)))
   throw new IllegalArgumentException("原双单档期已不可恢复或需要新增直发，请人工核对");
  // Withdraw only this apply's exact, unexecuted rows. A later guard/write failure rolls this back too.
  directPlanService.invalidateSwapPlans(relatedPlanIds);
  for(Long orderId:orderIds){
   RentalOrder current=locked.get(orderId);JsonNode target=original.get(orderId);
   Equipment originalEquipment=equipment.findByIdForUpdate(target.path("equipmentId").asLong());
   if(originalEquipment==null)throw new IllegalArgumentException("原设备已不存在");guard.require(current,originalEquipment.getCategoryId());
  }
  for(Long orderId:orderIds){
   RentalOrder current=locked.get(orderId);JsonNode target=original.get(orderId);
   Equipment originalEquipment=equipment.findByIdForUpdate(target.path("equipmentId").asLong());
   int updated=orders.update(null,new LambdaUpdateWrapper<RentalOrder>().eq(RentalOrder::getId,orderId).eq(RentalOrder::getEquipmentId,current.getEquipmentId())
    .eq(RentalOrder::getStatus,"CONFIRMED").isNull(RentalOrder::getSendTime).set(RentalOrder::getEquipmentId,originalEquipment.getId())
    .set(RentalOrder::getEquipmentName,originalEquipment.getName()).set(RentalOrder::getEquipmentSn,originalEquipment.getSn()));
   if(updated!=1)throw new IllegalArgumentException("双单回滚期间订单已变化，整组未写入");
  }
  suggestion.setStatus("ROLLED_BACK");suggestions.updateById(suggestion);
  ScheduleOptimizationAudit back=new ScheduleOptimizationAudit();back.setSuggestionId(id);back.setRentalOrderId(suggestion.getRentalOrderId());back.setAction("ROLLBACK");
  back.setBeforeJson(audit.getAfterJson());back.setAfterJson(audit.getBeforeJson());back.setDeleteStatus(false);audits.insert(back);
  optimization.invalidateRelatedEquipment(equipmentIds,id);return Collections.singletonMap("status","ROLLED_BACK");
 }
 private static Map<Long,JsonNode> indexMoves(JsonNode moves){Map<Long,JsonNode> result=new LinkedHashMap<>();if(moves!=null)for(JsonNode move:moves)result.put(move.path("orderId").asLong(),move);return result;}
 private JsonNode read(String raw){try{return json.readTree(raw);}catch(Exception e){throw new IllegalArgumentException("执行镜像异常，请人工核对",e);}}
 private JsonNode currentImage(RentalOrder order){try{return read(json.writeValueAsString(order));}catch(Exception e){throw new IllegalArgumentException("当前订单镜像异常，请人工核对",e);}}
}
