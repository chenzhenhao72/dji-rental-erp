package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.NiuniuAccountConfig;
import org.springframework.stereotype.Repository;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Repository
public interface NiuniuAccountConfigRepository extends BaseMapper<NiuniuAccountConfig> {
    @Select("SELECT (SELECT COUNT(*) FROM niuniu_order_snapshot WHERE delete_status=0 AND niuniu_account_id=#{id}) "
            + "+ (SELECT COUNT(*) FROM niuniu_qrcode_request WHERE delete_status=0 AND niuniu_account_id=#{id}) "
            + "+ (SELECT COUNT(*) FROM rental_order WHERE delete_status=0 AND niuniu_account_id=#{id})")
    int countBusinessReferences(@Param("id") Long id);

    /**
     * Keep the default-account transition in a mapper statement with an explicit
     * predicate.  MyBatis-Plus's block-attack interceptor rejects the lambda
     * update used for a first-account save after the logic-delete predicate is
     * stripped from the generated SQL.
     */
    @Update("UPDATE niuniu_account_config "
            + "SET is_default=0, modify_time=NOW() "
            + "WHERE delete_status=0 AND is_default=1 AND id != #{keepId}")
    int clearOtherDefaults(@Param("keepId") Long keepId);

    @Update("UPDATE niuniu_account_config "
            + "SET is_default=0, modify_time=NOW() "
            + "WHERE delete_status=0 AND is_default=1")
    int clearAllDefaults();
}
