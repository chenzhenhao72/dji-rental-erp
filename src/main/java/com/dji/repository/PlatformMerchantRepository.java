package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.PlatformMerchant;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Param;
import org.springframework.stereotype.Repository;

@Mapper
@Repository
public interface PlatformMerchantRepository extends BaseMapper<PlatformMerchant> {
    @Select("SELECT * FROM platform_merchant WHERE delete_status = 0 AND is_default = 1 LIMIT 1")
    PlatformMerchant findDefault();

    /** Bind/delete races lock the same merchant row before checking source-account references. */
    @Select("SELECT * FROM platform_merchant WHERE id = #{id} AND delete_status = 0 FOR UPDATE")
    PlatformMerchant findByIdForUpdate(@Param("id") Long id);
}
