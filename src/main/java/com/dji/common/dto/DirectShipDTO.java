package com.dji.common.dto;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

import java.time.LocalDate;

/**
 * 租客直发下一单：机器不回仓库，由本单客户直接寄给下一位客户。
 */
@Data
@ApiModel(description = "租客直发下一单")
public class DirectShipDTO {

    @ApiModelProperty("已保存的直发计划ID；运营计划联动入口必填")
    private Long directShipPlanId;

    @ApiModelProperty("接收直发的下一张订单ID")
    private Long nextOrderId;

    @ApiModelProperty("本单客户寄给下一位客户的快递单号")
    private String trackingNo;

    @ApiModelProperty("寄件时效（天），影响下一单的档期与设备持有人窗口")
    private Integer sendEstimateDays;

    @ApiModelProperty("上一单寄回时效（天）")
    private Integer returnEstimateDays;

    @ApiModelProperty("运营补录的实际发出日期；计划直发执行时必填，默认当天，可补录过去日期")
    private LocalDate actualShipDate;

    @ApiModelProperty("运营确认的预计送达日期；不得早于实际发出日期且须早于下一单起租日，同日送达由运营人工核实")
    private LocalDate expectedDeliveryDate;

    @ApiModelProperty("下一单寄件成本；计划直发未传时默认8元")
    private java.math.BigDecimal sendCost;

    @ApiModelProperty("闲管家快递公司编码（下一单来自闲管家店铺时必填，见 send() 同名字段）")
    private String xianguanjiaExpressCode;

    @ApiModelProperty("闲管家快递公司名称（同上）")
    private String xianguanjiaExpressName;

    @ApiModelProperty("闲管家发货地址ID（本系统地址库，选填）")
    private Long xianguanjiaSenderAddressId;
}
