package com.dji.common;

import com.dji.entity.RentalOrder;

import java.math.BigDecimal;

/**
 * 订单金额口径的单一出处。
 *
 * <p>一张订单的收入由两部分组成：机器租金 {@code totalRentalFee} + 随机配件 {@code accessoryFee}。
 * 免押费率、平台费率、推广佣金、BI 的 GMV <b>四个基数全部用两者之和</b>。</p>
 *
 * <p>之所以单独抽出来而不是各处 {@code a.add(b)}：这四处散落在利润计算和 BI 聚合里，
 * 任何一处漏加都会让「报表数字和订单页对不上」，而这种偏差极难被发现——
 * 金额看着都像模像样，只是少了一点。集中在这里，口径要改就改一个地方。</p>
 */
public final class OrderAmounts {

    private OrderAmounts() {
    }

    /** 订单实收：租金 + 配件费 */
    public static BigDecimal revenue(RentalOrder order) {
        if (order == null) {
            return BigDecimal.ZERO;
        }
        return nvl(order.getTotalRentalFee()).add(nvl(order.getAccessoryFee()));
    }

    /** Separate component: deliberately NOT a deposit or promoter fee base. */
    public static BigDecimal benefitRevenue(RentalOrder order) {
        return order == null ? BigDecimal.ZERO : nvl(order.getBenefitIncome());
    }

    public static BigDecimal totalRevenue(RentalOrder order) {
        return revenue(order).add(benefitRevenue(order));
    }

    public static BigDecimal nvl(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
