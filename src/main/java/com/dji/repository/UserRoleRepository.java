package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.UserRole;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface UserRoleRepository extends BaseMapper<UserRole> {

    /** 物理删除用户的所有角色关联（避免 @TableLogic 逻辑删除导致旧关联仍可查到） */
    @Delete("DELETE FROM sys_user_role WHERE user_id = #{userId}")
    int deletePhysicalByUserId(@Param("userId") Long userId);
}