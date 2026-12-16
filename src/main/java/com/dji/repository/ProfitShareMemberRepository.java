package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.ProfitShareMember;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface ProfitShareMemberRepository extends BaseMapper<ProfitShareMember> {

    @Select("SELECT id, group_id, user_id, user_name, cost_ratio, profit_ratio, create_time, create_user, modify_time, modify_user, delete_status FROM profit_share_member WHERE group_id = #{groupId} AND delete_status = 0 ORDER BY id ASC")
    List<ProfitShareMember> findByGroupId(Long groupId);
}
