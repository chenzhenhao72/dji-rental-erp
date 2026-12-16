package com.dji.service;

import com.dji.common.OrderProfitBreakdown;
import com.dji.entity.DepositPlatform;
import com.dji.entity.Platform;
import com.dji.common.OrderAmounts;
import com.dji.entity.RentalOrder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 订单利润统一计算器。
 * <p>Dashboard / 订单详情 / 分账计算共用，避免三处口径漂移。</p>
 */
@Service
@RequiredArgsConstructor
public class OrderProfitCalculator {

    private static final int SCALE = 3;

    private final PlatformService platformService;
    private final DepositPlatformService depositPlatformService;

    /** 仅计算，不回写订单字段 */
    public OrderProfitBreakdown calculate(RentalOrder order) {
        return calculate(order, false);
    }

    /**
     * 计算利润明细。
     * @param fillRatesOnOrder true 时把解析出的费率与成本字段写回订单对象（不持久化）
     */
    public OrderProfitBreakdown calculate(RentalOrder order, boolean fillRatesOnOrder) {
        if (order == null) {
            return empty();
        }
        if (LegacyHistoryMutationGuard.isImported(order.getHistorySourceSite())) {
            return historicalSnapshot(order);
        }

        // 收入 = 机器租金 + 随机配件费。免押费率、平台费率、推广佣金三个基数
        // 以及下面的利润都用它，口径集中在 OrderAmounts
        BigDecimal fee = OrderAmounts.revenue(order);
        BigDecimal sendCost = nvl(order.getSendCost());

        BigDecimal depositRate = resolveDepositFeeRate(order);
        BigDecimal depositRateCost = BigDecimal.ZERO.setScale(SCALE, RoundingMode.HALF_UP);
        if (fee.compareTo(BigDecimal.ZERO) > 0 && depositRate.compareTo(BigDecimal.ZERO) > 0) {
            depositRateCost = fee.multiply(depositRate).setScale(SCALE, RoundingMode.HALF_UP);
        }
        BigDecimal depositFixedFee = nvl(order.getDepositFixedFee());
        BigDecimal niuniuCost = depositRateCost.add(depositFixedFee).setScale(SCALE, RoundingMode.HALF_UP);

        BigDecimal platformRate = resolvePlatformFeeRate(order);
        BigDecimal cashCost = BigDecimal.ZERO.setScale(SCALE, RoundingMode.HALF_UP);
        if (fee.compareTo(BigDecimal.ZERO) > 0 && platformRate.compareTo(BigDecimal.ZERO) > 0) {
            cashCost = fee.multiply(platformRate).setScale(SCALE, RoundingMode.HALF_UP);
        }

        BigDecimal promoterCommission = resolvePromoterCommission(order, fee);
        BigDecimal benefitIncome = nvl(order.getBenefitIncome());
        BigDecimal benefitPlatformFee = nvl(order.getBenefitPlatformFee());
        BigDecimal orderProfit = fee.add(benefitIncome).subtract(benefitPlatformFee).subtract(sendCost).subtract(niuniuCost).subtract(cashCost)
                .subtract(promoterCommission).setScale(SCALE, RoundingMode.HALF_UP);

        if (fillRatesOnOrder) {
            order.setDepositFeeRate(depositRate);
            order.setPlatformFeeRate(platformRate);
            order.setNiuniuCost(niuniuCost);
            order.setCashCost(cashCost);
            order.setPromoterCommission(promoterCommission);
            order.setOrderProfit(orderProfit);
        }

        return OrderProfitBreakdown.builder()
                .totalRentalFee(fee)
                .sendCost(sendCost)
                .depositFeeRate(depositRate)
                .depositRateCost(depositRateCost)
                .depositFixedFee(depositFixedFee)
                .niuniuCost(niuniuCost)
                .platformFeeRate(platformRate)
                .cashCost(cashCost)
                .promoterCommission(promoterCommission)
                .benefitIncome(benefitIncome)
                .benefitPlatformFee(benefitPlatformFee)
                .benefitContribution(benefitIncome.subtract(benefitPlatformFee))
                .totalRevenue(fee.add(benefitIncome))
                .orderProfit(orderProfit)
                .build();
    }

    /** 计算并回写订单利润相关字段（不持久化） */
    public void fill(RentalOrder order) {
        calculate(order, true);
    }

    public BigDecimal calcOrderProfit(RentalOrder order) {
        return calculate(order).getOrderProfit();
    }

    public BigDecimal calcNiuniuCost(RentalOrder order) {
        return calculate(order).getNiuniuCost();
    }

    public BigDecimal calcCashCost(RentalOrder order) {
        return calculate(order).getCashCost();
    }

    /** Historical imports use the source profit snapshot; current rates must never rewrite history. */
    private OrderProfitBreakdown historicalSnapshot(RentalOrder order) {
        if (order.getOrderProfit() == null) {
            throw new IllegalStateException("旧站历史订单缺少原利润快照");
        }
        BigDecimal revenue = OrderAmounts.revenue(order);
        BigDecimal sendCost = nvl(order.getSendCost());
        BigDecimal depositFixedFee = nvl(order.getDepositFixedFee());
        BigDecimal niuniuCost = nvl(order.getNiuniuCost());
        BigDecimal depositRateCost = niuniuCost.subtract(depositFixedFee).setScale(SCALE, RoundingMode.HALF_UP);
        BigDecimal cashCost = nvl(order.getCashCost());
        BigDecimal promoterCommission = nvl(order.getPromoterCommission());
        BigDecimal benefitIncome = nvl(order.getBenefitIncome());
        BigDecimal benefitPlatformFee = nvl(order.getBenefitPlatformFee());
        return OrderProfitBreakdown.builder()
                .totalRentalFee(revenue)
                .sendCost(sendCost)
                .depositFeeRate(nvl(order.getDepositFeeRate()))
                .depositRateCost(depositRateCost)
                .depositFixedFee(depositFixedFee)
                .niuniuCost(niuniuCost)
                .platformFeeRate(nvl(order.getPlatformFeeRate()))
                .cashCost(cashCost)
                .promoterCommission(promoterCommission)
                .benefitIncome(benefitIncome)
                .benefitPlatformFee(benefitPlatformFee)
                .benefitContribution(benefitIncome.subtract(benefitPlatformFee))
                .totalRevenue(revenue.add(benefitIncome))
                .orderProfit(nvl(order.getOrderProfit()))
                .build();
    }

    private BigDecimal resolveDepositFeeRate(RentalOrder order) {
        BigDecimal rate = order.getDepositFeeRate();
        if (rate != null) {
            return rate;
        }
        if (order.getDepositPlatformId() != null) {
            rate = depositPlatformService.getFeeRateByDepositPlatformId(order.getDepositPlatformId());
        } else {
            DepositPlatform def = depositPlatformService.findDefault();
            rate = def != null && def.getFeeRate() != null ? def.getFeeRate() : BigDecimal.ZERO;
        }
        return rate != null ? rate : BigDecimal.ZERO;
    }

    private BigDecimal resolvePlatformFeeRate(RentalOrder order) {
        BigDecimal feeRate = order.getPlatformFeeRate();
        if (feeRate != null) {
            return feeRate;
        }
        if (order.getPlatformId() != null) {
            feeRate = platformService.getFeeRateByPlatformId(order.getPlatformId());
        } else {
            Platform def = platformService.findDefault();
            feeRate = def != null && def.getFeeRate() != null ? def.getFeeRate() : BigDecimal.ZERO;
        }
        return feeRate != null ? feeRate : BigDecimal.ZERO;
    }

    private BigDecimal resolvePromoterCommission(RentalOrder order, BigDecimal fee) {
        BigDecimal promoterCommission = order.getPromoterCommission();
        if (promoterCommission == null && order.getPromoterCommissionRate() != null
                && fee.compareTo(BigDecimal.ZERO) > 0) {
            promoterCommission = fee.multiply(order.getPromoterCommissionRate())
                    .setScale(SCALE, RoundingMode.HALF_UP);
        }
        return nvl(promoterCommission);
    }

    private static BigDecimal nvl(BigDecimal v) {
        return (v != null ? v : BigDecimal.ZERO).setScale(SCALE, RoundingMode.HALF_UP);
    }

    private static OrderProfitBreakdown empty() {
        return OrderProfitBreakdown.builder()
                .totalRentalFee(BigDecimal.ZERO.setScale(SCALE, RoundingMode.HALF_UP))
                .sendCost(BigDecimal.ZERO.setScale(SCALE, RoundingMode.HALF_UP))
                .depositFeeRate(BigDecimal.ZERO)
                .depositRateCost(BigDecimal.ZERO.setScale(SCALE, RoundingMode.HALF_UP))
                .depositFixedFee(BigDecimal.ZERO.setScale(SCALE, RoundingMode.HALF_UP))
                .niuniuCost(BigDecimal.ZERO.setScale(SCALE, RoundingMode.HALF_UP))
                .platformFeeRate(BigDecimal.ZERO)
                .cashCost(BigDecimal.ZERO.setScale(SCALE, RoundingMode.HALF_UP))
                .promoterCommission(BigDecimal.ZERO.setScale(SCALE, RoundingMode.HALF_UP))
                .benefitIncome(BigDecimal.ZERO).benefitPlatformFee(BigDecimal.ZERO).benefitContribution(BigDecimal.ZERO).totalRevenue(BigDecimal.ZERO)
                .orderProfit(BigDecimal.ZERO.setScale(SCALE, RoundingMode.HALF_UP))
                .build();
    }
}
