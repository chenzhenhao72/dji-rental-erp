package com.dji.common.vo;

import lombok.Data;

/** 来源账号绑定时可选的运营商户。 */
@Data
public class SourceAccountMerchantOptionVO {
    private Long platformId;
    private String platformName;
    private Long platformMerchantId;
    private String platformMerchantName;
    /** 已被同类型来源账号绑定；当前编辑项仍会返回但标记为占用。 */
    private Boolean occupied;
}
