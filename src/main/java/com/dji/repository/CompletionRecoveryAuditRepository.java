package com.dji.repository;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.AuditLog;
import org.apache.ibatis.annotations.*;
import org.springframework.stereotype.Repository;
/** Reuses audit_log; JSON keys are strictly scoped to this recovery protocol. */
@Repository
public interface CompletionRecoveryAuditRepository extends BaseMapper<AuditLog> {
    String FILTER = "module='完单异常恢复' AND delete_status=0";
    String SAFE_JSON = "IF(JSON_VALID(detail),detail,'{}')";
    @Select("SELECT * FROM audit_log WHERE "+FILTER+" AND action='CHECK' AND id=#{id}")
    AuditLog findRecoveryCheck(@Param("id") Long id);
    @Select("SELECT * FROM audit_log WHERE "+FILTER+" AND action=#{action} AND JSON_UNQUOTE(JSON_EXTRACT("+SAFE_JSON+",'$.requestId'))=#{requestId} AND JSON_UNQUOTE(JSON_EXTRACT("+SAFE_JSON+",'$.idempotencyKey'))=#{key} ORDER BY id DESC LIMIT 1")
    AuditLog findRecoveryEvent(@Param("requestId") String requestId,@Param("key") String key,@Param("action") String action);
    @Select("SELECT * FROM audit_log WHERE "+FILTER+" AND action='CLAIM' AND JSON_UNQUOTE(JSON_EXTRACT("+SAFE_JSON+",'$.requestId'))=#{requestId} ORDER BY id DESC LIMIT 1")
    AuditLog findLatestClaim(@Param("requestId") String requestId);
}
