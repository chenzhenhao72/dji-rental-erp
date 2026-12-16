package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.AuditLog;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface AuditLogRepository extends BaseMapper<AuditLog> {

    @Select("SELECT DISTINCT operator_name FROM audit_log WHERE operator_name IS NOT NULL AND operator_name != '' ORDER BY operator_name")
    List<String> findDistinctOperatorNames();

    @Select("SELECT DISTINCT a.operator_name FROM audit_log a INNER JOIN sys_user u ON a.operator_name = u.name WHERE u.delete_status = 0 AND u.status = 1 AND a.operator_name IS NOT NULL AND a.operator_name != '' ORDER BY a.operator_name")
    List<String> findActiveOperatorNames();

    @Select("SELECT DISTINCT a.operator_name FROM audit_log a INNER JOIN sys_user u ON a.operator_name = u.name WHERE u.delete_status = 1 AND a.operator_name IS NOT NULL AND a.operator_name != '' ORDER BY a.operator_name")
    List<String> findDeletedOperatorNames();
}
