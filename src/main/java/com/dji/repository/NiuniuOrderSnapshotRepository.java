package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.NiuniuOrderSnapshot;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.springframework.stereotype.Repository;

@Repository
public interface NiuniuOrderSnapshotRepository extends BaseMapper<NiuniuOrderSnapshot> {

    @Select("SELECT * FROM niuniu_order_snapshot WHERE delete_status = 0 AND external_order_no = #{orderNo} LIMIT 1")
    NiuniuOrderSnapshot findByExternalOrderNo(@Param("orderNo") String orderNo);

    @Select("SELECT * FROM niuniu_order_snapshot WHERE delete_status = 0 AND niuniu_account_id = #{accountId} AND external_order_no = #{orderNo} LIMIT 1")
    NiuniuOrderSnapshot findByAccountIdAndExternalOrderNo(@Param("accountId") Long accountId, @Param("orderNo") String orderNo);

    @Select("SELECT * FROM niuniu_order_snapshot WHERE niuniu_account_id = #{accountId} AND external_order_no = #{orderNo} LIMIT 1")
    NiuniuOrderSnapshot findAnyByAccountIdAndExternalOrderNo(@Param("accountId") Long accountId, @Param("orderNo") String orderNo);

    @Update("UPDATE niuniu_order_snapshot SET delete_status = 0, rental_order_id = NULL "
            + "WHERE id = #{id} AND delete_status = 1")
    int restoreDeletedById(@Param("id") Long id);

    @Select("SELECT COUNT(*) FROM niuniu_order_snapshot WHERE delete_status = 0 AND external_order_no = #{orderNo}")
    int countByExternalOrderNo(@Param("orderNo") String orderNo);

    @Select("SELECT * FROM niuniu_order_snapshot WHERE delete_status = 0 AND rental_order_id = #{rentalOrderId} LIMIT 1")
    NiuniuOrderSnapshot findByRentalOrderId(@Param("rentalOrderId") Long rentalOrderId);

    @Select("SELECT * FROM niuniu_order_snapshot WHERE delete_status = 0 AND external_order_no = #{orderNo} LIMIT 1 FOR UPDATE")
    NiuniuOrderSnapshot findByExternalOrderNoForUpdate(@Param("orderNo") String orderNo);

    @Select("SELECT * FROM niuniu_order_snapshot WHERE delete_status = 0 AND rental_order_id = #{rentalOrderId} LIMIT 1 FOR UPDATE")
    NiuniuOrderSnapshot findByRentalOrderIdForUpdate(@Param("rentalOrderId") Long rentalOrderId);

    /**
     * Link/unlink uses a current read so another application instance cannot
     * overwrite the local association while the two sides are being updated.
     */
    @Select("SELECT * FROM niuniu_order_snapshot WHERE delete_status = 0 AND id = #{id} FOR UPDATE")
    NiuniuOrderSnapshot findByIdForUpdate(@Param("id") Long id);

    @Update("UPDATE niuniu_order_snapshot SET completion_state=#{state},external_status=#{externalStatus},version=version+1,last_sync_time=NOW() "
            +"WHERE id=#{id} AND delete_status=0 AND version=#{version}")
    int reconcileCompletion(@Param("id") Long id,@Param("version") Integer version,@Param("state") String state,@Param("externalStatus") Integer externalStatus);

    @Update("UPDATE niuniu_order_snapshot SET completion_state='PROCESSING', version=version+1 "
            + "WHERE id=#{id} AND delete_status=0 AND COALESCE(completion_state,'READY')='READY'")
    int claimCompletion(@Param("id") Long id);

    @Update("UPDATE niuniu_order_snapshot SET completion_state=#{state}, external_status=#{externalStatus}, "
            + "last_sync_time=NOW(), version=version+1 WHERE id=#{id} AND delete_status=0 AND completion_state='PROCESSING'")
    int finishCompletion(@Param("id") Long id, @Param("state") String state,
                         @Param("externalStatus") Integer externalStatus);
}
