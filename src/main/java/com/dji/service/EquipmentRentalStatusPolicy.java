package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.dji.common.EquipmentStatusRules;
import com.dji.common.OrderStatusRules;
import com.dji.entity.Equipment;
import com.dji.entity.RentalOrder;
import com.dji.repository.RentalOrderRepository;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.stream.Collectors;

/** Current physical occupancy, distinct from future schedule availability. */
public final class EquipmentRentalStatusPolicy {
    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private EquipmentRentalStatusPolicy() {}

    public static String resolve(List<RentalOrder> orders, LocalDate today) {
        List<RentalOrder> active = orders == null ? Collections.emptyList() : orders.stream()
                .filter(Objects::nonNull).filter(o -> !Boolean.TRUE.equals(o.getDeleteStatus()))
                .collect(Collectors.toList());
        for (RentalOrder order : active) {
            if (OrderStatusRules.requiresReturnVerification(order.getStatus())) return EquipmentStatusRules.RENTED;
            if (OrderStatusRules.CONFIRMED.equals(order.getStatus())
                    && order.getStartDate() != null && order.getEndDate() != null) {
                LocalDate start = order.getStartDate().minusDays(days(order.getSendEstimateDays()));
                LocalDate end = order.getEndDate().plusDays(days(order.getReturnEstimateDays()));
                if (!today.isBefore(start) && !today.isAfter(end)) return EquipmentStatusRules.RENTED;
            }
            for (RentalOrder next : active) {
                if (OrderStatusRules.occupiesSchedule(next.getStatus())
                        && DirectShipHandoffPolicy.occupiesExecutedDirectShipGap(order, next, today))
                    return EquipmentStatusRules.RENTED;
            }
        }
        return EquipmentStatusRules.AVAILABLE;
    }

    public static Map<Long, String> current(RentalOrderRepository repository, Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) return Collections.emptyMap();
        List<RentalOrder> orders = repository.selectList(new QueryWrapper<RentalOrder>()
                .in("equipment_id", ids).eq("delete_status", 0)
                .and(w -> w.in("status", OrderStatusRules.scheduleOccupyingStatuses())
                        .or().isNotNull("direct_ship_to_order_id")));
        Map<Long,List<RentalOrder>> groups = (orders == null ? Collections.<RentalOrder>emptyList() : orders)
                .stream().filter(Objects::nonNull).filter(o -> o.getEquipmentId() != null)
                .collect(Collectors.groupingBy(RentalOrder::getEquipmentId));
        LocalDate today = LocalDate.now(ZONE);
        Map<Long,String> result = new HashMap<>();
        for (Long id : ids) result.put(id, resolve(groups.get(id),today));
        return result;
    }

    public static String current(RentalOrderRepository repository, Long id) {
        return id == null ? EquipmentStatusRules.AVAILABLE
                : current(repository, Collections.singletonList(id)).get(id);
    }

    public static void attach(List<Equipment> equipment, RentalOrderRepository repository) {
        List<Long> ids = equipment.stream().filter(e -> !Boolean.TRUE.equals(e.getSyncReadOnly())).map(Equipment::getId).filter(Objects::nonNull).collect(Collectors.toList());
        Map<Long,String> status = current(repository, ids);
        for (Equipment item : equipment) {
            if (Boolean.TRUE.equals(item.getSyncReadOnly())) { item.setRentalStatus(item.getStatus()); continue; }
            item.setRentalStatus(status.getOrDefault(item.getId(), EquipmentStatusRules.AVAILABLE));
            if (EquipmentStatusRules.AVAILABLE.equals(item.getStatus()) || EquipmentStatusRules.RENTED.equals(item.getStatus()))
                item.setStatus(item.getRentalStatus());
        }
    }

    public static String requireWritable(String requested, String existing, String derived) {
        String target = requested == null ? existing : EquipmentStatusRules.requireKnown(requested);
        if (EquipmentStatusRules.AVAILABLE.equals(target) || EquipmentStatusRules.RENTED.equals(target)) {
            if (requested != null && !target.equals(derived))
                throw new IllegalArgumentException("设备当前状态为" + (EquipmentStatusRules.RENTED.equals(derived) ? "已租" : "可租") + "，请刷新后重试");
            return derived;
        }
        return target;
    }
    private static int days(Integer value) { return value == null ? 0 : Math.max(0,value); }
}
