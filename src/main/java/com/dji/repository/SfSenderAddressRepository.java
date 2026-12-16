package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.SfSenderAddress;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

@Repository
public interface SfSenderAddressRepository extends BaseMapper<SfSenderAddress> {
    String COLUMNS = "id, user_id, contact_name, contact_mobile, province, city, district, address, "
            + "create_time, create_user, modify_time, modify_user, delete_status";

    @Select("SELECT " + COLUMNS + " FROM sf_sender_address WHERE delete_status = 0 AND user_id = #{userId} LIMIT 1")
    SfSenderAddress findByUserId(@Param("userId") Long userId);

    @Select("SELECT " + COLUMNS + " FROM sf_sender_address WHERE delete_status = 0 AND user_id = #{userId} LIMIT 1 FOR UPDATE")
    SfSenderAddress findByUserIdForUpdate(@Param("userId") Long userId);
}
