package com.dji.repository;
import com.dji.entity.*;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.*;
import org.springframework.stereotype.Repository;
@Repository public interface PayrollPaymentRepository extends BaseMapper<PayrollPayment>    {
    @Select("SELECT * FROM payroll_payment WHERE request_id=#{id} AND delete_status=0") PayrollPayment byRequest(@Param("id") String id);
}
