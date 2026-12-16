package com.dji.common.dto;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

import java.math.BigDecimal;

@Data
@ApiModel("运营平台商户DTO")
public class PlatformMerchantDTO {
    private Long id;
    private Long platformId;
    private String name;
    private BigDecimal feeRate;
    private String remark;
    private Long ownerUserId;
    @ApiModelProperty("是否设为全局默认运营商户")
    private Boolean isDefault;
}
