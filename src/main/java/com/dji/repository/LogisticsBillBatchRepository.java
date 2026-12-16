package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.LogisticsBillBatch;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

@Repository
public interface LogisticsBillBatchRepository extends BaseMapper<LogisticsBillBatch> {
    @Select("SELECT * FROM logistics_bill_batch WHERE delete_status=0 AND carrier_code=#{carrierCode} "
            + "AND source_type=#{sourceType} AND file_sha256=#{fileSha256} LIMIT 1")
    LogisticsBillBatch findByFileHash(@Param("carrierCode") String carrierCode,
                                      @Param("sourceType") String sourceType,
                                      @Param("fileSha256") String fileSha256);

    @Select("SELECT * FROM logistics_bill_batch WHERE delete_status=0 AND id=#{id} FOR UPDATE")
    LogisticsBillBatch findByIdForUpdate(@Param("id") Long id);
}
