package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.User;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface UserRepository extends BaseMapper<User> {

    /** Payroll selector projection: no passwords, contact data or management metadata. */
    @Select("SELECT id,username,name,status FROM sys_user WHERE delete_status=0 ORDER BY id")
    List<java.util.Map<String,Object>> payrollSelector();

    @Select("SELECT id, username, password, name, sex, mobile, email, avatar, status, create_time, create_user, modify_time, modify_user, delete_status FROM sys_user WHERE delete_status = 0 AND username = #{username}")
    User findByUsername(@Param("username") String username);

    @Select("SELECT id, username, password, name, sex, mobile, email, avatar, status, create_time, create_user, modify_time, modify_user, delete_status FROM sys_user WHERE delete_status = 0 AND id = #{id}")
    User findById(@Param("id") Long id);

    @Select("SELECT id, username, name, status, create_time FROM sys_user WHERE delete_status = 0 AND status = 1 ORDER BY create_time DESC")
    List<User> listActiveUsers();

    @Select("SELECT id, username, name, status, create_time FROM sys_user WHERE delete_status = 1 ORDER BY create_time DESC")
    List<User> listDeletedUsers();
}
