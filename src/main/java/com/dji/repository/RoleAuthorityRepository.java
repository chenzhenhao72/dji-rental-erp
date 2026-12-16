package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.RoleAuthority;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface RoleAuthorityRepository extends BaseMapper<RoleAuthority> {

    @Delete("DELETE FROM sys_role_authority WHERE role_id = #{roleId}")
    int deletePhysicalByRoleId(@Param("roleId") Long roleId);
}