package com.dji.common.dto;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

import javax.validation.constraints.Email;
import javax.validation.constraints.Max;
import javax.validation.constraints.Min;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Pattern;
import javax.validation.constraints.Size;

@Data
@ApiModel("个人资料修改参数")
public class ProfileUpdateDTO {

    @NotBlank(message = "姓名不能为空")
    @Size(max = 50, message = "姓名长度不能超过50个字符")
    @ApiModelProperty(value = "姓名", required = true)
    private String name;

    @NotNull(message = "请选择性别")
    @Min(value = 1, message = "性别参数不正确")
    @Max(value = 2, message = "性别参数不正确")
    @ApiModelProperty(value = "性别：1男，2女", required = true)
    private Integer sex;

    @Pattern(regexp = "^$|^1[3-9]\\d{9}$", message = "手机号格式不正确")
    @ApiModelProperty("手机号")
    private String mobile;

    @Email(message = "邮箱格式不正确")
    @Size(max = 100, message = "邮箱长度不能超过100个字符")
    @ApiModelProperty("邮箱")
    private String email;
}
