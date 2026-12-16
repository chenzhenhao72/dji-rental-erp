package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.SfFeeSyncControl;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

@Repository
public interface SfFeeSyncControlRepository extends BaseMapper<SfFeeSyncControl> {
    @Select("SELECT id, control_key, permission_circuit_open, last_error_code, last_error_message, create_time, create_user, "
            + "modify_time, modify_user, delete_status FROM sf_fee_sync_control WHERE delete_status=0 AND control_key=#{key} FOR UPDATE")
    SfFeeSyncControl findByControlKeyForUpdate(@Param("key") String key);

    @Select("SELECT id, control_key, permission_circuit_open, last_error_code, last_error_message, create_time, create_user, "
            + "modify_time, modify_user, delete_status FROM sf_fee_sync_control WHERE delete_status=0 AND control_key=#{key}")
    SfFeeSyncControl findByControlKey(@Param("key") String key);
}
