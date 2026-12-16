package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.LogisticsCompany;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

@Repository
public interface LogisticsCompanyRepository extends BaseMapper<LogisticsCompany> {

    @Select("SELECT id, name, code, contact, mobile, address, description, sf_phone_suffixes, sort, status, create_time, create_user, modify_time, modify_user, delete_status FROM logistics_company WHERE delete_status = 0 AND code = #{code}")
    LogisticsCompany findByCode(@Param("code") String code);

    @Select("SELECT id, name, code, contact, mobile, address, description, sf_phone_suffixes, sort, status, create_time, create_user, modify_time, modify_user, delete_status FROM logistics_company WHERE delete_status = 0 AND id = #{id}")
    LogisticsCompany findById(@Param("id") Long id);
}
