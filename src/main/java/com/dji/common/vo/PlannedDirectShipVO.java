package com.dji.common.vo;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

@Data
@ApiModel(description = "运营计划中的已保存直发关系")
public class PlannedDirectShipVO {
    @ApiModelProperty("直发计划ID")
    private Long planId;
    @ApiModelProperty("上一单ID")
    private Long fromOrderId;
    @ApiModelProperty("上一单订单号")
    private String fromOrderNo;
    @ApiModelProperty("上一单客户摘要")
    private String fromCustomerName;
    @ApiModelProperty("下一单ID")
    private Long toOrderId;
    @ApiModelProperty("下一单订单号")
    private String toOrderNo;
    @ApiModelProperty("下一单客户摘要")
    private String toCustomerName;
    @ApiModelProperty("最低运输天数")
    private Integer minTransportDays;
}
