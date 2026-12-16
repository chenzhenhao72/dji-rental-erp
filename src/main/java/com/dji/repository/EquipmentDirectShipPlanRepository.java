package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.EquipmentDirectShipPlan;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface EquipmentDirectShipPlanRepository extends BaseMapper<EquipmentDirectShipPlan> {
    String COLUMNS = "id, equipment_id, from_order_id, to_order_id, min_transport_days, status, "
            + "actualized_at, invalid_reason, create_time, create_user, modify_time, modify_user, delete_status";
    String QUALIFIED_COLUMNS = "p.id, p.equipment_id, p.from_order_id, p.to_order_id, p.min_transport_days, p.status, "
            + "p.actualized_at, p.invalid_reason, p.create_time, p.create_user, p.modify_time, p.modify_user, p.delete_status";

    @Select("SELECT " + COLUMNS + " FROM equipment_direct_ship_plan "
            + "WHERE delete_status = 0 AND status = 'PLANNED' AND from_order_id = #{orderId} LIMIT 1 FOR UPDATE")
    EquipmentDirectShipPlan findPlannedFromForUpdate(@Param("orderId") Long orderId);

    @Select("SELECT " + COLUMNS + " FROM equipment_direct_ship_plan "
            + "WHERE delete_status = 0 AND status = 'PLANNED' AND to_order_id = #{orderId} LIMIT 1 FOR UPDATE")
    EquipmentDirectShipPlan findPlannedToForUpdate(@Param("orderId") Long orderId);

    @Select("SELECT " + COLUMNS + " FROM equipment_direct_ship_plan "
            + "WHERE delete_status = 0 AND id = #{planId} LIMIT 1 FOR UPDATE")
    EquipmentDirectShipPlan findByIdForUpdate(@Param("planId") Long planId);

    @Select("SELECT " + COLUMNS + " FROM equipment_direct_ship_plan "
            + "WHERE delete_status = 0 AND status IN ('PLANNED','DRAFT') "
            + "AND (from_order_id = #{orderId} OR to_order_id = #{orderId}) ORDER BY id FOR UPDATE")
    List<EquipmentDirectShipPlan> findOpenRelatedForUpdate(@Param("orderId") Long orderId);

    @Select("SELECT " + COLUMNS + " FROM equipment_direct_ship_plan "
            + "WHERE delete_status = 0 AND status IN ('PLANNED','DRAFT','EXECUTED') "
            + "AND (from_order_id = #{orderId} OR to_order_id = #{orderId}) ORDER BY id FOR UPDATE")
    List<EquipmentDirectShipPlan> findProtectedRelatedForUpdate(@Param("orderId") Long orderId);

    @Select("<script>SELECT " + QUALIFIED_COLUMNS + " FROM equipment_direct_ship_plan p "
            + "JOIN rental_order f ON f.id=p.from_order_id "
            + "JOIN rental_order t ON t.id=p.to_order_id "
            + "WHERE p.delete_status = 0 AND p.status = 'PLANNED' "
            + "AND f.delete_status = 0 AND t.delete_status = 0 "
            + "AND f.status IN ('CONFIRMED','SHIPPED','DELIVERED','RETURNING','SENT') "
            + "AND t.status IN ('CONFIRMED','SHIPPED','DELIVERED','RETURNING','SENT') AND p.equipment_id IN "
            + "<foreach collection='equipmentIds' item='id' open='(' separator=',' close=')'>#{id}</foreach> "
            + "ORDER BY p.equipment_id, p.id</script>")
    List<EquipmentDirectShipPlan> findPlannedByEquipmentIds(@Param("equipmentIds") List<Long> equipmentIds);

    @Select("SELECT " + QUALIFIED_COLUMNS + " FROM equipment_direct_ship_plan p "
            + "JOIN rental_order f ON f.id=p.from_order_id "
            + "JOIN rental_order t ON t.id=p.to_order_id "
            + "WHERE p.delete_status = 0 AND p.status = 'PLANNED' AND p.equipment_id = #{equipmentId} "
            + "AND f.delete_status = 0 AND t.delete_status = 0 "
            + "AND f.status IN ('CONFIRMED','SHIPPED','DELIVERED','RETURNING','SENT') "
            + "AND t.status IN ('CONFIRMED','SHIPPED','DELIVERED','RETURNING','SENT') ORDER BY p.id FOR UPDATE")
    List<EquipmentDirectShipPlan> findPlannedByEquipmentIdForUpdate(@Param("equipmentId") Long equipmentId);

    @Update("UPDATE equipment_direct_ship_plan p "
            + "JOIN rental_order f ON f.id=p.from_order_id "
            + "JOIN rental_order t ON t.id=p.to_order_id "
            + "SET p.status='INVALID', p.invalid_reason='关联订单已结束，直发计划失效' "
            + "WHERE p.delete_status=0 AND p.status IN ('PLANNED','DRAFT') AND p.equipment_id=#{equipmentId} "
            + "AND (f.delete_status=1 OR t.delete_status=1 "
            + "OR f.status IN ('CANCELLED','COMPLETED') OR t.status IN ('CANCELLED','COMPLETED'))")
    int invalidateTerminalPlansByEquipment(@Param("equipmentId") Long equipmentId);
}
