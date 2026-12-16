package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.ScheduleOptimizationAudit;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

@Repository
public interface ScheduleOptimizationAuditRepository extends BaseMapper<ScheduleOptimizationAudit> {
    @Select("SELECT id, suggestion_id, action, rental_order_id, before_json, after_json, idempotency_key, create_time, create_user, modify_time, modify_user, delete_status FROM schedule_optimization_audit WHERE delete_status=0 AND suggestion_id=#{suggestionId} AND action='APPLY' ORDER BY id DESC LIMIT 1")
    ScheduleOptimizationAudit findLastApply(@Param("suggestionId") Long suggestionId);
    @Select("SELECT id FROM schedule_optimization_audit WHERE delete_status=0 AND suggestion_id=#{suggestionId} "
            + "AND action='APPLY' AND idempotency_key=#{idempotencyKey} LIMIT 1")
    ScheduleOptimizationAudit findAppliedIdempotency(@Param("suggestionId") Long suggestionId,
                                                     @Param("idempotencyKey") String idempotencyKey);
}
