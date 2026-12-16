package com.dji.common.vo;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@ApiModel(description = "运营计划操作日志条目")
public class OpsLogVO {

    @ApiModelProperty("日志ID")
    private Long logId;

    @ApiModelProperty("操作时间")
    private LocalDateTime createTime;

    @ApiModelProperty("操作人")
    private String operatorName;

    @ApiModelProperty("操作类型")
    private String action;

    @ApiModelProperty("操作详情(JSON)")
    private String detail;

    @ApiModelProperty("订单ID")
    private Long orderId;

    @ApiModelProperty("订单编号")
    private String orderNo;

    @ApiModelProperty("设备名称")
    private String equipmentName;

    @ApiModelProperty("客户名称")
    private String customerName;

    @ApiModelProperty("客户手机号")
    private String customerMobile;

    @ApiModelProperty("租期开始")
    private LocalDate startDate;

    @ApiModelProperty("租期结束")
    private LocalDate endDate;

    @ApiModelProperty("发货单号")
    private String trackingNoSend;

    @ApiModelProperty("退货单号")
    private String trackingNoReturn;

    @ApiModelProperty("订单创建时间")
    private LocalDateTime orderCreateTime;

    @ApiModelProperty("预计寄件天数")
    private Integer sendEstimateDays;

    @ApiModelProperty("预计归还天数")
    private Integer returnEstimateDays;

    @ApiModelProperty("创建人")
    private String createUserName;
}
