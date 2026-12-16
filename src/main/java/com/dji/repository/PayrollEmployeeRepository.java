package com.dji.repository;
import com.dji.entity.*;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.*;
import org.springframework.stereotype.Repository;
@Repository public interface PayrollEmployeeRepository extends BaseMapper<PayrollEmployee>    {
    @Results(  {
        @Result(column="username",property="username"),@Result(column="user_name",property="userName")
    }
    )     @Select("SELECT * FROM payroll_employee WHERE id=#{id} AND delete_status=0 FOR UPDATE") PayrollEmployee lockId(@Param("id") Long id);
    @Delete("DELETE FROM payroll_employee WHERE month_id=#{id}") int removeDraft(@Param("id") Long id);
}
