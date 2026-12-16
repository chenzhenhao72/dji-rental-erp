package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.EquipmentSale;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

@Repository
public interface EquipmentSaleRepository extends BaseMapper<EquipmentSale> {
    @Select("SELECT id, equipment_id, purchase_price_snapshot, sale_price, sold_at, sold_by, "
            + "settlement_status, settlement_date, settlement_note, settled_at, settled_by, "
            + "create_time, create_user, modify_time, modify_user, delete_status "
            + "FROM eq_equipment_sale WHERE delete_status = 0 AND equipment_id = #{equipmentId} "
            + "LIMIT 1 FOR UPDATE")
    EquipmentSale findByEquipmentIdForUpdate(@Param("equipmentId") Long equipmentId);

    @Select("SELECT id, equipment_id, purchase_price_snapshot, sale_price, sold_at, sold_by, "
            + "settlement_status, settlement_date, settlement_note, settled_at, settled_by, "
            + "create_time, create_user, modify_time, modify_user, delete_status "
            + "FROM eq_equipment_sale WHERE delete_status = 0 AND id = #{id} LIMIT 1 FOR UPDATE")
    EquipmentSale findByIdForUpdate(@Param("id") Long id);
}
