package com.dji.common.vo;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.AccessLevel;
import lombok.Data;
import lombok.Getter;

import java.math.BigDecimal;

@Data
@ApiModel(description = "利润计算明细")
public class ProfitDetailVO {
    private Long benefitRecordId;
    private String benefitOrderNo;
    private java.math.BigDecimal benefitIncome;
    private java.math.BigDecimal benefitPlatformFee;
    private String benefitReviewStatus;

    @ApiModelProperty("C 总租金")
    private BigDecimal totalRentalFee;

    @ApiModelProperty("其中随机配件金额，0 表示本单没有配件")
    private BigDecimal accessoryFee;

    @ApiModelProperty("B 快递成本")
    private BigDecimal sendCost;

    @ApiModelProperty("A 押金服务费")
    private BigDecimal niuniuCost;

    @ApiModelProperty("押金费率")
    private BigDecimal depositFeeRate;

    @ApiModelProperty("免押比例费用")
    private BigDecimal depositRateCost;

    @ApiModelProperty("每单固定免押费用快照")
    private BigDecimal depositFixedFee;

    @ApiModelProperty("押金平台名")
    private String depositPlatformName;

    @ApiModelProperty("免押商户名")
    private String depositPlatformMerchantName;

    @ApiModelProperty("D 平台软件服务费")
    private BigDecimal cashCost;

    @ApiModelProperty("平台手续费率")
    private BigDecimal feeRate;

    @ApiModelProperty("运营平台名")
    private String platformName;

    @ApiModelProperty("运营商户名")
    private String platformMerchantName;

    @ApiModelProperty("推广佣金")
    private BigDecimal promoterCommission;

    @ApiModelProperty("推广员名称")
    private String promoterName;

    @ApiModelProperty("佣金比例")
    private BigDecimal promoterCommissionRate;

    @ApiModelProperty("E 利润")
    private BigDecimal orderProfit;

    @ApiModelProperty("收入归属人")
    private String incomeUserName;

    @ApiModelProperty("快递费归属人")
    private String expressUserName;

    @ApiModelProperty("押金服务费归属人")
    private String depositFeeUserName;

    @ApiModelProperty("软件服务费归属人")
    private String softwareFeeUserName;

    @ApiModelProperty("推广佣金归属人")
    private String promoterCommissionUserName;

    @ApiModelProperty("A 描述文案")
    @Getter(AccessLevel.NONE)
    private String aDesc;

    @ApiModelProperty("D 描述文案")
    @Getter(AccessLevel.NONE)
    private String dDesc;

    @ApiModelProperty("E 描述文案")
    @Getter(AccessLevel.NONE)
    private String eDesc;

    @JsonProperty("aDesc")
    public String getADesc() { return aDesc; }

    @JsonProperty("dDesc")
    public String getDDesc() { return dDesc; }

    @JsonProperty("eDesc")
    public String getEDesc() { return eDesc; }
}
