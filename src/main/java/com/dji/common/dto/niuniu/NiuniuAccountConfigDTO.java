package com.dji.common.dto.niuniu;

import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;

@Data
public class NiuniuAccountConfigDTO {
    @ApiModelProperty("账号ID；编辑时必传")
    private Long id;

    @ApiModelProperty(value = "绑定的免押商户", required = true)
    private Long depositPlatformMerchantId;

    @ApiModelProperty("是否启用，默认启用")
    private Boolean enabled;

    @ApiModelProperty("是否设为默认账号")
    private Boolean isDefault;
    @NotBlank(message = "牛牛账号不能为空")
    @Size(max = 100, message = "牛牛账号长度不能超过100个字符")
    @ApiModelProperty(value = "牛牛登录账号", required = true)
    private String username;

    @Size(max = 200, message = "牛牛密码长度不能超过200个字符")
    @ApiModelProperty(value = "牛牛登录密码；编辑时留空表示保持原密码")
    private String password;

    @Override
    public String toString() {
        return "NiuniuAccountConfigDTO{username='***', password='***'}";
    }
}
