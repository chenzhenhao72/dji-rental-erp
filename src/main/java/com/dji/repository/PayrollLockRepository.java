package com.dji.repository;
import com.dji.entity.*;
import org.apache.ibatis.annotations.*;
import java.util.*;
@org.springframework.stereotype.Repository public interface PayrollLockRepository    {
    @Select("SELECT * FROM eq_equipment WHERE delete_status=0 ORDER BY id FOR UPDATE") List<Equipment> equipment();
    @Select("SELECT * FROM eq_equipment_sale WHERE delete_status=0 ORDER BY equipment_id,id FOR UPDATE") List<EquipmentSale> sales();
    @Select("SELECT * FROM cash_flow WHERE id=#{id} AND delete_status=0 FOR UPDATE") CashFlow cash(@Param("id") Long id);
    @Select("SELECT * FROM eq_equipment WHERE delete_status=0 ORDER BY id") List<Equipment> readEquipment();
    @Select("SELECT * FROM eq_equipment_sale WHERE delete_status=0 ORDER BY equipment_id,id") List<EquipmentSale> readSales();
    @Select("SELECT COUNT(*) FROM profit_share_settlement WHERE month=#{month} AND status='SETTLED' AND delete_status=0 FOR UPDATE") int settled(@Param("month") String month);
}
