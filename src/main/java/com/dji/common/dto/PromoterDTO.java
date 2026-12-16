package com.dji.common.dto;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

import java.math.BigDecimal;

@Data
@ApiModel("推广员DTO")
public class PromoterDTO {

    @ApiModelProperty("推广员ID")
    private Long id;

    @ApiModelProperty(value = "推广员姓名", required = false)
    private String name;

    @ApiModelProperty(value = "手机号", required = false)
    private String phone;

    @ApiModelProperty(value = "推广编号", required = false)
    private String code;

    @ApiModelProperty(value = "涨价比例（小数，如 0.20=涨20%）", required = false)
    private BigDecimal markupRate;

    @ApiModelProperty(value = "佣金比例（小数，如 0.10=抽10%）", required = false)
    private BigDecimal commissionRate;

    @ApiModelProperty(value = "状态（1=启用，0=停用）", required = false)
    private Integer status;

    @ApiModelProperty(value = "备注", required = false)
    private String remark;

    @ApiModelProperty(value = "查询密码（公开页面查询时需验证）", required = false)
    private String queryPassword;
}
