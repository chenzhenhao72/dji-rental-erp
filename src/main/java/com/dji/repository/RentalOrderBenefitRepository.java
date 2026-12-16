package com.dji.repository;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.RentalOrderBenefit;
import org.apache.ibatis.annotations.*;
import org.springframework.stereotype.Repository;
@Repository public interface RentalOrderBenefitRepository extends BaseMapper<RentalOrderBenefit> {
    @Select("SELECT * FROM rental_order_benefit WHERE source_snapshot_id=#{id} AND delete_status=0")
    RentalOrderBenefit findBySource(@Param("id") Long id);
    @Select("SELECT * FROM rental_order_benefit WHERE source_snapshot_id=#{id} AND delete_status=0 FOR UPDATE")
    RentalOrderBenefit lockSource(@Param("id") Long id);
    @Select("SELECT * FROM rental_order_benefit WHERE rental_order_id=#{id} AND delete_status=0 FOR UPDATE")
    RentalOrderBenefit lockRental(@Param("id") Long id);
    @Select("SELECT * FROM rental_order_benefit WHERE id=#{id} AND delete_status=0 FOR UPDATE")
    RentalOrderBenefit lockId(@Param("id") Long id);
}
