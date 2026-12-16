package com.dji.entity;

import com.baomidou.mybatisplus.annotation.*;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sys_user")
public class User extends BasePojo {

    private String username;
    @JsonIgnore
    private String password;
    private String name;
    private Integer sex;
    private String mobile;
    private String email;
    private String avatar;
    private Boolean status;
}
