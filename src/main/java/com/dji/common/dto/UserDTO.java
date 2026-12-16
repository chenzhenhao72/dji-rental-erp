package com.dji.common.dto;

import lombok.Data;
import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import javax.validation.constraints.NotBlank;

@Data
public class UserDTO {
    @ApiModelProperty(value = "用户ID", required = false)
    private Long id;
    @NotBlank(message = "用户名不能为空", groups = AddValidator.class)
    @ApiModelProperty(value = "用户名", required = true)
    private String username;
    @ApiModelProperty(value = "密码", required = true)
    private String password;
    @ApiModelProperty(value = "姓名", required = true)
    private String name;
    @ApiModelProperty(value = "性别", required = false)
    private Integer sex;
    @ApiModelProperty(value = "手机号", required = false)
    private String mobile;
    @ApiModelProperty(value = "邮箱", required = false)
    private String email;
    @ApiModelProperty(value = "头像", required = false)
    private String avatar;
    @ApiModelProperty(value = "状态", required = false)
    private Boolean status;

    public interface AddValidator {}
}