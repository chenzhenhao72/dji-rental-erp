package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.DepositPlatformMerchant;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

@Mapper
@Repository
public interface DepositPlatformMerchantRepository extends BaseMapper<DepositPlatformMerchant> {
    @Select("SELECT * FROM deposit_platform_merchant WHERE delete_status = 0 AND is_default = 1 LIMIT 1")
    DepositPlatformMerchant findDefault();
}
