package com.dji.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sys_role")
public class Role extends BasePojo {

    private String name;
    private String code;
    private String description;
    private Integer sort;
    private Boolean status;
}
