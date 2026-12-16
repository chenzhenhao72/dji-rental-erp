package com.dji.common.dto;

import lombok.Data;
import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
public class CashFlowDTO {

    @ApiModelProperty(value = "记录ID", required = false)
    private Long id;
    @ApiModelProperty(value = "类型（1=入账 2=出账）", required = false)
    private Integer type;
    @ApiModelProperty(value = "金额", required = false)
    private BigDecimal amount;
    @ApiModelProperty(value = "发生时间", required = false)
    private LocalDateTime occurTime;
    @ApiModelProperty(value = "用途说明", required = false)
    private String description;
    @ApiModelProperty(value = "支付方式（WECHAT/ALIPAY/CASH/BANK）", required = false)
    private String payMethod;
    @ApiModelProperty(value = "账单号", required = false)
    private String billNo;
    @ApiModelProperty(value = "银行信息（银行卡时填写）", required = false)
    private String bankInfo;
    @ApiModelProperty(value = "状态", required = false)
    private Boolean status;
    @ApiModelProperty(value = "创建人ID（编辑时可选修改）", required = false)
    private Long createUser;
}
