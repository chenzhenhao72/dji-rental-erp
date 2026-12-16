package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.RentalSchedule;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;
import java.time.LocalDate;
import java.util.List;

@Repository
public interface RentalScheduleRepository extends BaseMapper<RentalSchedule> {

    @Select("SELECT id, equipment_id, start_date, end_date, type, status, customer_name, customer_mobile, price, deposit, remark, create_time, create_user, modify_time, modify_user, delete_status FROM eq_rental_schedule WHERE delete_status = 0 AND equipment_id = #{equipmentId} " +
           "AND ((start_date <= #{endDate} AND end_date >= #{startDate})) " +
           "AND status NOT IN ('CANCELLED') ORDER BY start_date")
    List<RentalSchedule> findByEquipmentIdAndDateRange(@Param("equipmentId") Long equipmentId,
                                                       @Param("startDate") LocalDate startDate,
                                                       @Param("endDate") LocalDate endDate);

    @Select("SELECT id, equipment_id, start_date, end_date, type, status, customer_name, customer_mobile, price, deposit, remark, create_time, create_user, modify_time, modify_user, delete_status FROM eq_rental_schedule WHERE delete_status = 0 AND equipment_id = #{equipmentId} " +
           "AND end_date >= #{today} AND status NOT IN ('CANCELLED', 'COMPLETED') ORDER BY start_date")
    List<RentalSchedule> findUpcomingByEquipmentId(@Param("equipmentId") Long equipmentId,
                                                   @Param("today") LocalDate today);

    @Select("SELECT id, equipment_id, start_date, end_date, type, status, customer_name, customer_mobile, price, deposit, remark, create_time, create_user, modify_time, modify_user, delete_status FROM eq_rental_schedule WHERE delete_status = 0 AND id = #{id}")
    RentalSchedule findById(@Param("id") Long id);
}
