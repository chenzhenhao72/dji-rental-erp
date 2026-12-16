package com.dji.common.vo;

import lombok.Data;
import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;

@Data
public class UserInfoVO {
    @ApiModelProperty(value = "用户ID", required = false)
    private Long id;
    @ApiModelProperty(value = "用户名", required = false)
    private String username;
    @ApiModelProperty(value = "姓名", required = false)
    private String name;
    @ApiModelProperty(value = "性别", required = false)
    private Integer sex;
    @ApiModelProperty(value = "手机号", required = false)
    private String mobile;
    @ApiModelProperty(value = "邮箱", required = false)
    private String email;
    @ApiModelProperty(value = "头像", required = false)
    private String avatar;
}