package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.SfFeeSyncChange;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface SfFeeSyncChangeRepository extends BaseMapper<SfFeeSyncChange> {
    @Select("SELECT id, run_id, rental_order_id, fee_query_id, source_type, source_record_id, bill_item_id, before_send_cost, before_order_profit, after_send_cost, "
            + "after_order_profit, restored_at, create_time, create_user, modify_time, modify_user, delete_status "
            + "FROM sf_fee_sync_change WHERE delete_status=0 AND run_id=#{runId} AND restored_at IS NULL ORDER BY id DESC FOR UPDATE")
    List<SfFeeSyncChange> findUnrestoredByRunIdForUpdate(@Param("runId") String runId);
}
