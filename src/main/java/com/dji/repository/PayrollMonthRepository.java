package com.dji.repository;
import com.dji.entity.*;
import java.util.List;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.*;
import org.springframework.stereotype.Repository;
@Repository public interface PayrollMonthRepository extends BaseMapper<PayrollMonth>    {
    @Select("SELECT *, payroll_month AS month FROM payroll_month WHERE payroll_month=#{month} AND delete_status=0 ORDER BY id FOR UPDATE") List<PayrollMonth> lockByMonth(@Param("month") String month);
    @Select("SELECT *, payroll_month AS month FROM payroll_month WHERE payroll_month=#{month} AND source_site='LOCAL' AND delete_status=0 FOR UPDATE") PayrollMonth lockMonth(@Param("month") String month);
    @Select("SELECT *, payroll_month AS month FROM payroll_month WHERE id=#{id} AND delete_status=0 FOR UPDATE") PayrollMonth lockId(@Param("id") Long id);
}
