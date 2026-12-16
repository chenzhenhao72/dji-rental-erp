package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.ScheduleOptimizationSuggestion;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ScheduleOptimizationSuggestionRepository extends BaseMapper<ScheduleOptimizationSuggestion> {
    String COLUMNS = "id, suggestion_key, basis_hash, scan_run_id, suggestion_type, status, rental_order_id, "
            + "current_equipment_id, recommended_equipment_id, reason, best_plan_json, alternatives_json, "
            + "detected_at, last_seen_at, applied_at, ignored_at, invalidated_at, handled_by, "
            + "create_time, create_user, modify_time, modify_user, delete_status";

    @Select("SELECT " + COLUMNS + " FROM schedule_optimization_suggestion WHERE delete_status=0 "
            + "AND suggestion_key=#{suggestionKey} AND basis_hash=#{basisHash} LIMIT 1")
    ScheduleOptimizationSuggestion findVersion(@Param("suggestionKey") String suggestionKey,
                                               @Param("basisHash") String basisHash);

    @Select("SELECT " + COLUMNS + " FROM schedule_optimization_suggestion WHERE delete_status=0 "
            + "AND id=#{id} FOR UPDATE")
    ScheduleOptimizationSuggestion findByIdForUpdate(@Param("id") Long id);

    @Select("SELECT " + COLUMNS + " FROM schedule_optimization_suggestion WHERE delete_status=0 "
            + "AND status='PENDING' ORDER BY CASE suggestion_type WHEN 'CONFLICT_RESOLUTION' THEN 0 WHEN 'CONSOLIDATION' THEN 1 ELSE 2 END, detected_at DESC")
    List<ScheduleOptimizationSuggestion> findPending();

    @Select("SELECT " + COLUMNS + " FROM schedule_optimization_suggestion WHERE delete_status=0 "
            + "AND status='IGNORED' ORDER BY id")
    List<ScheduleOptimizationSuggestion> findIgnored();

    @Select("SELECT " + COLUMNS + " FROM schedule_optimization_suggestion WHERE delete_status=0 "
            + "AND status IN ('PENDING','IGNORED') ORDER BY id FOR UPDATE")
    List<ScheduleOptimizationSuggestion> findSelectionHistoryForUpdate();

    @Update("UPDATE schedule_optimization_suggestion SET status='INVALID', invalidated_at=NOW(), "
            + "reason=CONCAT(reason, '（条件已变化）') WHERE delete_status=0 AND status='PENDING' "
            + "AND (scan_run_id IS NULL OR scan_run_id<>#{runId})")
    int invalidatePendingNotSeen(@Param("runId") String runId);
}
