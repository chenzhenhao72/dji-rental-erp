package com.dji.common;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 单笔订单利润拆解明细。
 * <p>公式：租金 − 快递费 −（免押比例费用 + 每单固定免押费）− 平台软件服务费 − 推广佣金</p>
 */
@Data
@Builder
public class OrderProfitBreakdown {
    private BigDecimal totalRentalFee;
    private BigDecimal sendCost;
    private BigDecimal depositFeeRate;
    private BigDecimal depositRateCost;
    private BigDecimal depositFixedFee;
    private BigDecimal niuniuCost;
    private BigDecimal platformFeeRate;
    private BigDecimal cashCost;
    private BigDecimal promoterCommission;
    private BigDecimal orderProfit;
    private BigDecimal benefitIncome;
    private BigDecimal benefitPlatformFee;
    private BigDecimal benefitContribution;
    private BigDecimal totalRevenue;
}
