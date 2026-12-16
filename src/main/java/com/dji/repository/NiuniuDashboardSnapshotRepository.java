package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.NiuniuDashboardSnapshot;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

@Repository
public interface NiuniuDashboardSnapshotRepository extends BaseMapper<NiuniuDashboardSnapshot> {

    @Select("SELECT * FROM niuniu_dashboard_snapshot WHERE delete_status=0 AND niuniu_account_id=#{accountId} LIMIT 1")
    NiuniuDashboardSnapshot findByAccountId(@Param("accountId") Long accountId);
}
