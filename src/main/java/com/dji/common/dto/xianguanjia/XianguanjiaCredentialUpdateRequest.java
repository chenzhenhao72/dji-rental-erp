package com.dji.common.dto.xianguanjia;

import lombok.Data;

/** 更新店铺 AppKey/AppSecret（敏感信息，单独接口，不落日志、不回显明文）。 */
@Data
public class XianguanjiaCredentialUpdateRequest {
    private String appKey;
    private String appSecret;
}
