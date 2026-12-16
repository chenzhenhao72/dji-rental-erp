package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.SchedulePlacementOperation;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

@Repository
public interface SchedulePlacementOperationRepository extends BaseMapper<SchedulePlacementOperation> {
    String COLUMNS = "id, actor_id, idempotency_key, request_hash, rental_order_id, plan_version, before_json, after_json, "
            + "create_time, create_user, modify_time, modify_user, delete_status";
    @Select("SELECT " + COLUMNS + " FROM schedule_placement_operation WHERE actor_id=#{actorId} AND idempotency_key=#{key} AND delete_status=0")
    SchedulePlacementOperation findByActorAndKey(@Param("actorId") Long actorId, @Param("key") String key);
}
