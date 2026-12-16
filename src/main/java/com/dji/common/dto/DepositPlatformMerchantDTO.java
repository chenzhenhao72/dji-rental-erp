package com.dji.common.dto;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

import java.math.BigDecimal;

@Data
@ApiModel("免押平台商户DTO")
public class DepositPlatformMerchantDTO {
    private Long id;
    private Long depositPlatformId;
    private String name;
    private BigDecimal feeRate;
    private String remark;
    private Long ownerUserId;
    @ApiModelProperty("是否设为全局默认免押商户")
    private Boolean isDefault;
}
