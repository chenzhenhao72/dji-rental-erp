package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.SfFeeSyncRun;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

@Repository
public interface SfFeeSyncRunRepository extends BaseMapper<SfFeeSyncRun> {
    @Select("SELECT id, run_id, status, scanned_count, queried_count, applied_count, retry_count, manual_review_count, "
            + "skipped_count, permission_denied_count, error_message, started_at, finished_at, create_time, create_user, "
            + "modify_time, modify_user, delete_status FROM sf_fee_sync_run WHERE delete_status=0 AND run_id=#{runId} FOR UPDATE")
    SfFeeSyncRun findByRunIdForUpdate(@Param("runId") String runId);
}
