package com.dji.common.dto;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

import java.math.BigDecimal;

@Data
@ApiModel("运营平台DTO")
public class PlatformDTO {

    @ApiModelProperty(value = "平台ID", required = false)
    private Long id;

    @ApiModelProperty(value = "平台名称", required = false)
    private String name;

    @ApiModelProperty(value = "平台代码", required = false)
    private String code;

    @ApiModelProperty(value = "手续费率（小数，如 0.016）", required = false)
    private BigDecimal feeRate;

    @ApiModelProperty(value = "备注", required = false)
    private String remark;

    @ApiModelProperty(value = "是否默认平台", required = false)
    private Boolean isDefault;
}