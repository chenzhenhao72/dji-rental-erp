package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.dji.common.vo.CashFlowVo;
import com.dji.common.PageDTO;
import com.dji.entity.CashFlow;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface CashFlowRepository extends BaseMapper<CashFlow> {
    List<CashFlowVo> findPage(Page<CashFlowVo> page, @Param("dto") PageDTO dto);

    /** 按月份查询资金流动（用于分账统计） */
    @Select("SELECT id, type, amount, occur_time, description, pay_method, bill_no, bank_info, create_time, create_user, modify_time, modify_user, delete_status FROM cash_flow WHERE delete_status = 0 AND DATE_FORMAT(occur_time, '%Y-%m') = #{month}")
    List<CashFlow> findByMonth(@Param("month") String month);

    /** 查询所有有资金流的月份（去重） */
    @Select("SELECT DISTINCT DATE_FORMAT(occur_time, '%Y-%m') AS month FROM cash_flow WHERE delete_status = 0 AND occur_time IS NOT NULL ORDER BY month DESC")
    List<String> findDistinctMonths();
}
