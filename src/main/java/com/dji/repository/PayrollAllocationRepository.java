package com.dji.repository;
import com.dji.entity.*;
import java.util.List;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.*;
import org.springframework.stereotype.Repository;
@Repository public interface PayrollAllocationRepository extends BaseMapper<PayrollAllocation>    {
    @Select("SELECT * FROM payroll_allocation WHERE month_id=#{id} AND delete_status=0 AND revision=(SELECT MAX(revision) FROM payroll_allocation WHERE month_id=#{id} AND delete_status=0) ORDER BY equipment_id") List<PayrollAllocation> latest(@Param("id") Long id);
}
