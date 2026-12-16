package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.NiuniuQrCodeRequest;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

@Repository
public interface NiuniuQrCodeRequestRepository extends BaseMapper<NiuniuQrCodeRequest> {

    @Select("SELECT * FROM niuniu_qrcode_request WHERE delete_status = 0 AND request_key = #{requestKey} LIMIT 1")
    NiuniuQrCodeRequest findByRequestKey(@Param("requestKey") String requestKey);

    @Select("SELECT COUNT(*) FROM niuniu_qrcode_request WHERE delete_status = 0 AND request_key = #{requestKey}")
    int countByRequestKey(@Param("requestKey") String requestKey);

    @Select("SELECT * FROM niuniu_qrcode_request WHERE delete_status = 0 AND niuniu_account_id = #{accountId} AND request_key = #{requestKey} LIMIT 1")
    NiuniuQrCodeRequest findByAccountIdAndRequestKey(@Param("accountId") Long accountId,
                                                      @Param("requestKey") String requestKey);

    @Select("SELECT * FROM niuniu_qrcode_request WHERE delete_status = 0 AND id = #{id} FOR UPDATE")
    NiuniuQrCodeRequest findByIdForUpdate(@Param("id") Long id);

    @Select("SELECT COUNT(*) FROM niuniu_qrcode_request WHERE delete_status = 0 AND niuniu_account_id = #{accountId} AND status IN ('PREPARING_SUBMISSION','PENDING_CONFIRMATION','RETRYABLE_PRE_SUBMISSION_FAILURE')")
    int countPendingByAccountId(@Param("accountId") Long accountId);
}
