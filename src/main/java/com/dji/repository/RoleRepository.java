package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.Role;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;
import java.util.List;

@Repository
public interface RoleRepository extends BaseMapper<Role> {

    @Select("SELECT r.id, r.name, r.code, r.description, r.sort, r.status, r.create_time, r.create_user, r.modify_time, r.modify_user, r.delete_status FROM sys_role r " +
            "INNER JOIN sys_user_role ur ON r.id = ur.role_id " +
            "WHERE ur.user_id = #{userId} AND (ur.delete_status IS NULL OR ur.delete_status = 0) " +
            "AND r.delete_status = 0 AND r.status = 1")
    List<Role> findByUserId(@Param("userId") Long userId);

    @Select("SELECT id, name, code, description, sort, status, create_time, create_user, modify_time, modify_user, delete_status FROM sys_role WHERE delete_status = 0 AND status = 1")
    List<Role> findAllActive();
}