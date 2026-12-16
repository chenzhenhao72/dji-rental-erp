package com.dji.common.dto;

import lombok.Data;
import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;

@Data
public class LoginDTO {
    @NotBlank(message = "用户名不能为空")
    @ApiModelProperty(value = "用户名", required = true)
    @Size(max = 64, message = "用户名长度不能超过64个字符")
    private String username;
    @NotBlank(message = "密码不能为空")
    @ApiModelProperty(value = "密码", required = true)
    @Size(max = 128, message = "密码长度不能超过128个字符")
    private String password;
    @ApiModelProperty(value = "验证码ID")
    private String captchaId;
    @ApiModelProperty(value = "验证码")
    private String captchaCode;
}
