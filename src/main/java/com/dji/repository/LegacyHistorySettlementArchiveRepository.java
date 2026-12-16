package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.LegacyHistorySettlementArchive;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;
import java.util.List;

@Repository
public interface LegacyHistorySettlementArchiveRepository extends BaseMapper<LegacyHistorySettlementArchive> {
    // Source group ids belong to the original site, not profit_share_group on this site.
    String SETTLED = " FROM legacy_history_settlement_archive WHERE source_table='profit_share_settlement' AND status='SETTLED'";

    @Select("SELECT DISTINCT month" + SETTLED)
    List<String> findSettledMonths();

    @Select("SELECT EXISTS(SELECT 1" + SETTLED + " AND month=#{month})")
    boolean hasSettledMonth(@Param("month") String month);

    @Select("SELECT id, source_group_id, source_group_name, settle_time, result_data, missing_detail, missing_reason" +
            SETTLED + " AND month=#{month} ORDER BY settle_time DESC, id DESC")
    List<LegacyHistorySettlementArchive> findSettledByMonth(@Param("month") String month);

}
