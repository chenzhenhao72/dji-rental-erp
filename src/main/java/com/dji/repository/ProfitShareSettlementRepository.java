package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.ProfitShareSettlement;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

@Repository
public interface ProfitShareSettlementRepository extends BaseMapper<ProfitShareSettlement> {

    @Select("SELECT DISTINCT month FROM profit_share_settlement WHERE group_id=#{groupId} AND status='SETTLED' AND delete_status=0")
    java.util.List<String> findSettledMonths(@Param("groupId") Long groupId);

    @Select("SELECT name FROM profit_share_group WHERE id=#{groupId}")
    String findGroupName(@Param("groupId") Long groupId);

    @Select("SELECT id, group_id, month, status, settle_time, result_data, create_time, create_user, modify_time, modify_user, delete_status FROM profit_share_settlement WHERE group_id = #{groupId} AND month = #{month} AND delete_status = 0")
    ProfitShareSettlement findByGroupAndMonth(@Param("groupId") Long groupId, @Param("month") String month);
    @org.apache.ibatis.annotations.Select("SELECT * FROM profit_share_settlement WHERE delete_status=0 AND group_id=#{groupId} AND month=#{month} ORDER BY id FOR UPDATE")
    ProfitShareSettlement lockByGroupAndMonth(@org.apache.ibatis.annotations.Param("groupId") Long groupId, @org.apache.ibatis.annotations.Param("month") String month);
}
