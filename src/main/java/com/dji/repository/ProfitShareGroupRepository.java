package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.ProfitShareGroup;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface ProfitShareGroupRepository extends BaseMapper<ProfitShareGroup> {

    @Select("SELECT id, name, code, description, sort, status, create_time, create_user, modify_time, modify_user, delete_status FROM profit_share_group WHERE id = #{id} AND delete_status = 0")
    ProfitShareGroup findById(Long id);
}
