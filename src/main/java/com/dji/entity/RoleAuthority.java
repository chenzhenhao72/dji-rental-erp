package com.dji.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sys_role_authority")
public class RoleAuthority extends BasePojo {

    private Long roleId;
    private Long authorityId;
}
