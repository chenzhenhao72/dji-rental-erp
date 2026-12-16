package com.dji.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sys_authority")
public class Authority extends BasePojo {

    private String name;
    private String path;
    private String permission;
    private String icon;
    private Integer type;
    private Long parentId;
    private Integer sort;
    private Boolean status;

    @TableField(exist = false)
    private List<Authority> children;
}
