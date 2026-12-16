package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.ScheduleOptimizationRun;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

@Repository
public interface ScheduleOptimizationRunRepository extends BaseMapper<ScheduleOptimizationRun> {
    @Select("SELECT id, run_id, status, scanned_count, suggestion_count, invalidated_count, error_message, "
            + "started_at, finished_at, create_time, create_user, modify_time, modify_user, delete_status "
            + "FROM schedule_optimization_run WHERE delete_status=0 ORDER BY started_at DESC, id DESC LIMIT 1")
    ScheduleOptimizationRun findLatest();
}
