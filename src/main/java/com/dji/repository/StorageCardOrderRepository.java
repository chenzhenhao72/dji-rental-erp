package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.StorageCardOrder;
import com.dji.entity.PlatformMerchant;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.springframework.stereotype.Repository;

@Mapper
@Repository
public interface StorageCardOrderRepository extends BaseMapper<StorageCardOrder> {
    @Select("SELECT id FROM sys_user WHERE id=#{userId} FOR UPDATE")
    Long lockCreateActor(@Param("userId") Long userId);

    @Select("SELECT * FROM platform_merchant WHERE id=#{id} AND delete_status=0 FOR UPDATE")
    PlatformMerchant findActiveMerchantForUpdate(@Param("id") Long id);
    @Select("SELECT * FROM storage_card_order WHERE id=#{id} AND delete_status=0 FOR UPDATE")
    StorageCardOrder findActiveByIdForUpdate(@Param("id") Long id);

    @Select("SELECT * FROM storage_card_order WHERE id=#{id} FOR UPDATE")
    StorageCardOrder findIncludingDeletedByIdForUpdate(@Param("id") Long id);

    @Select("SELECT * FROM storage_card_order WHERE id=#{id}")
    StorageCardOrder findIncludingDeletedById(@Param("id") Long id);

    @Update("UPDATE storage_card_order SET delete_status=1,version=version+1,modify_time=CURRENT_TIMESTAMP,modify_user=#{userId} WHERE id=#{id} AND delete_status=0")
    int logicDeleteById(@Param("id") Long id, @Param("userId") Long userId);

    @Update("UPDATE storage_card_order SET delete_status=0,version=version+1,modify_time=CURRENT_TIMESTAMP,modify_user=#{userId} WHERE id=#{id} AND delete_status=1")
    int restoreById(@Param("id") Long id, @Param("userId") Long userId);

    @Select("SELECT * FROM storage_card_order WHERE create_user=#{userId} AND request_key=#{requestKey} LIMIT 1")
    StorageCardOrder findByRequestKey(@Param("userId") Long userId, @Param("requestKey") String requestKey);

    @Select("SELECT * FROM storage_card_order WHERE platform_merchant_id=#{merchantId} AND external_order_no=#{externalOrderNo} LIMIT 1")
    StorageCardOrder findByExternalOrderNo(@Param("merchantId") Long merchantId, @Param("externalOrderNo") String externalOrderNo);
}
