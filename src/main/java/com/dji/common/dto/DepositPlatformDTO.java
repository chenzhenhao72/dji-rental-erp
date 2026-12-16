package com.dji.common.dto;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

import java.math.BigDecimal;

@Data
@ApiModel("免押平台DTO")
public class DepositPlatformDTO {

    @ApiModelProperty(value = "免押平台ID")
    private Long id;

    @ApiModelProperty(value = "免押平台名称")
    private String name;

    @ApiModelProperty(value = "免押平台代码")
    private String code;

    @ApiModelProperty(value = "手续费率（小数，如 0.016）")
    private BigDecimal feeRate;

    @ApiModelProperty(value = "每张新订单固定免押费用（元）")
    private BigDecimal fixedFee;

    @ApiModelProperty(value = "备注")
    private String remark;

    @ApiModelProperty(value = "是否默认免押平台")
    private Boolean isDefault;
}
