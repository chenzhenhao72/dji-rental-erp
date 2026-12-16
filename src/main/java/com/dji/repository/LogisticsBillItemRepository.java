package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.LogisticsBillItem;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface LogisticsBillItemRepository extends BaseMapper<LogisticsBillItem> {
    @Select("SELECT * FROM logistics_bill_item WHERE delete_status=0 AND id=#{id} FOR UPDATE")
    LogisticsBillItem findByIdForUpdate(@Param("id") Long id);

    @Select("SELECT * FROM logistics_bill_item WHERE delete_status=0 AND source_fingerprint=#{fingerprint} "
            + "AND status NOT IN ('ROLLED_BACK','EXCLUDED') ORDER BY id ASC LIMIT 1")
    LogisticsBillItem findActiveByFingerprint(@Param("fingerprint") String fingerprint);

    @Select("<script>SELECT * FROM logistics_bill_item WHERE delete_status=0 AND batch_id=#{batchId} "
            + "AND id IN <foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach> "
            + "ORDER BY rental_order_id ASC, id ASC FOR UPDATE</script>")
    List<LogisticsBillItem> findSelectedForUpdate(@Param("batchId") Long batchId,
                                                  @Param("ids") List<Long> ids);

    @Select("SELECT * FROM logistics_bill_item WHERE delete_status=0 AND batch_id=#{batchId} "
            + "AND status='APPLIED' ORDER BY id DESC FOR UPDATE")
    List<LogisticsBillItem> findAppliedForUpdate(@Param("batchId") Long batchId);

    @Select("SELECT COUNT(*) FROM logistics_bill_item WHERE delete_status=0 AND batch_id=#{batchId} "
            + "AND status='PENDING_CONFIRMATION'")
    int countPending(@Param("batchId") Long batchId);

    @Select("SELECT * FROM logistics_bill_item WHERE delete_status=0 AND rental_order_id=#{orderId} "
            + "ORDER BY create_time DESC, id DESC")
    List<LogisticsBillItem> findByOrderId(@Param("orderId") Long orderId);
}
