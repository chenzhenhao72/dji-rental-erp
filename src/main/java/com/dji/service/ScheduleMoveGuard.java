package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.entity.*;
import com.dji.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.stream.Collectors;

/** Read-only eligibility and locked recheck; never changes accessory quantities/prices. */
@Service @RequiredArgsConstructor
public class ScheduleMoveGuard {
 private final SfShipmentRepository shipments;
 private final EquipmentDirectShipPlanService directPlans;
 private final RentalOrderAccessoryRepository lines;
 private final AccessoryRepository accessories;
 private final AccessoryCategoryRepository categories;
 public String reason(RentalOrder order, Long categoryId, boolean locked) {
  if(order==null || Boolean.TRUE.equals(order.getDeleteStatus()) || !"CONFIRMED".equals(order.getStatus()) || order.getSendTime()!=null
   || order.getEndDate()==null || order.getEndDate().isBefore(LocalDate.now(ZoneId.of("Asia/Shanghai")))) return "订单已发货或不属于未来已确认订单";
  if(StringUtils.hasText(order.getTrackingNoSend()))return "已有寄出单号，请先处理寄件";
  if((locked?shipments.findActiveByOrderIdForUpdate(order.getId()):shipments.findActiveByOrderId(order.getId()))!=null)return "已有有效寄件，请先处理寄件";
  if(order.getDirectShipToOrderId()!=null || directPlans.hasPlannedRelated(order.getId()))return "已有受保护直发计划，请转普通编辑核对";
  List<RentalOrderAccessory> ls=lines.findByOrderId(order.getId());
  if(ls==null || ls.isEmpty()) return null;
  List<Long> ids=ls.stream().map(RentalOrderAccessory::getAccessoryId).filter(Objects::nonNull).distinct().sorted().collect(Collectors.toList());
  if(ids.size()==0)return "配件档案缺失，请转普通编辑核对";
  if(locked)accessories.lockByIds(ids);
  List<Accessory> archive=accessories.selectList(new LambdaQueryWrapper<Accessory>().in(Accessory::getId,ids).eq(Accessory::getDeleteStatus,false));
  if(archive.size()!=ids.size())return "配件档案缺失，请转普通编辑核对";
  List<AccessoryCategory> fits=categories.selectList(new LambdaQueryWrapper<AccessoryCategory>().in(AccessoryCategory::getAccessoryId,ids).eq(AccessoryCategory::getCategoryId,categoryId));
  for(Accessory a:archive){
   if(!Boolean.TRUE.equals(a.getStatus()))return "配件已停用，请转普通编辑核对";
   if(!Boolean.TRUE.equals(a.getFitAll()) && fits.stream().noneMatch(f->Objects.equals(a.getId(),f.getAccessoryId())))return "配件与目标机型不兼容，请转普通编辑核对";
  }
  return null;
 }
 public void require(RentalOrder order,Long categoryId){String reason=reason(order,categoryId,true);if(reason!=null)throw new IllegalArgumentException(reason);}
}
