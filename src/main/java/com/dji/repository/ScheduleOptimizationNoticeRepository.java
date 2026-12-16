package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.ScheduleOptimizationNotice;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

@Repository
public interface ScheduleOptimizationNoticeRepository extends BaseMapper<ScheduleOptimizationNotice> {
    @Select("SELECT id, suggestion_id, user_id, basis_hash, notified_at, read_at, create_time, create_user, "
            + "modify_time, modify_user, delete_status FROM schedule_optimization_notice WHERE delete_status=0 "
            + "AND suggestion_id=#{suggestionId} AND user_id=#{userId} AND basis_hash=#{basisHash} LIMIT 1")
    ScheduleOptimizationNotice findVersion(@Param("suggestionId") Long suggestionId,
                                           @Param("userId") Long userId,
                                           @Param("basisHash") String basisHash);
}
