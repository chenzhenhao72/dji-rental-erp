package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.Authority;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.Set;

@Repository
public interface AuthorityRepository extends BaseMapper<Authority> {

    @Select("SELECT DISTINCT a.permission FROM sys_authority a " +
            "INNER JOIN sys_role_authority ra ON a.id = ra.authority_id AND ra.delete_status = 0 " +
            "INNER JOIN sys_role r ON ra.role_id = r.id AND r.delete_status = 0 AND r.status = 1 " +
            "INNER JOIN sys_user_role ur ON r.id = ur.role_id AND ur.delete_status = 0 " +
            "WHERE ur.user_id = #{userId} AND a.delete_status = 0 AND a.status = 1 AND a.permission IS NOT NULL")
    Set<String> findPermissionsByUserId(@Param("userId") Long userId);

    @Select("SELECT a.id, a.name, a.path, a.permission, a.icon, a.type, a.parent_id, a.sort, a.status, a.create_time, a.create_user, a.modify_time, a.modify_user, a.delete_status FROM sys_authority a " +
            "INNER JOIN sys_role_authority ra ON a.id = ra.authority_id AND ra.delete_status = 0 " +
            "INNER JOIN sys_role r ON ra.role_id = r.id AND r.delete_status = 0 AND r.status = 1 " +
            "INNER JOIN sys_user_role ur ON r.id = ur.role_id AND ur.delete_status = 0 " +
            "WHERE ur.user_id = #{userId} AND a.delete_status = 0 AND a.status = 1 AND a.type = 1 " +
            "ORDER BY a.sort")
    List<Authority> findMenusByUserId(@Param("userId") Long userId);

    @Select("SELECT id, name, path, permission, icon, type, parent_id, sort, status, create_time, create_user, modify_time, modify_user, delete_status FROM sys_authority WHERE delete_status = 0 AND status = 1 AND type = 1 ORDER BY sort")
    List<Authority> findAllMenus();

    @Select("SELECT id, name, path, permission, icon, type, parent_id, sort, status, create_time, create_user, modify_time, modify_user, delete_status FROM sys_authority WHERE permission = #{permission} AND delete_status = 0 LIMIT 1")
    Authority findByPermission(@Param("permission") String permission);
}
