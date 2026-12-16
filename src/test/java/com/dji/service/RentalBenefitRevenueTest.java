package com.dji.service;
import com.dji.entity.RentalOrder;
import com.dji.common.OrderAmounts;
import com.dji.common.OrderProfitBreakdown;
import org.junit.jupiter.api.Test;
import org.springframework.util.ReflectionUtils;
import java.math.BigDecimal;
import java.lang.reflect.Field;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
class RentalBenefitRevenueTest {
    private RentalOrder order() {
        RentalOrder o = new RentalOrder();
        o.setTotalRentalFee(new BigDecimal("100")); o.setAccessoryFee(new BigDecimal("20"));
        o.setPlatformFeeRate(new BigDecimal("0.016")); o.setDepositFeeRate(new BigDecimal("0.02"));
        o.setPromoterCommissionRate(new BigDecimal("0.1")); o.setSendCost(new BigDecimal("7"));
        return o;
    }
    private void benefit(RentalOrder o, String income, String fee) {
        for (String name : new String[]{"benefitIncome", "benefitPlatformFee"}) {
            Field f = ReflectionUtils.findField(RentalOrder.class, name);
            assertNotNull(f, "Server-owned benefit component missing: " + name);
            ReflectionUtils.makeAccessible(f); ReflectionUtils.setField(f, o, new BigDecimal(name.equals("benefitIncome") ? income : fee));
        }
    }
    private OrderProfitBreakdown calculate(RentalOrder o) {
        return new OrderProfitCalculator(mock(PlatformService.class), mock(DepositPlatformService.class)).calculate(o);
    }
    @Test void benefitAddsOnlyNetRevenueAndNeverChangesRentalFeeBases() {
        RentalOrder o=order(); benefit(o,"30", "0.480");
        OrderProfitBreakdown p=calculate(o);
        assertEquals(new BigDecimal("120"), OrderAmounts.revenue(o));
        assertEquals(new BigDecimal("2.400"), p.getNiuniuCost());
        assertEquals(new BigDecimal("12.000"), p.getPromoterCommission());
        assertEquals(new BigDecimal("126.200"), p.getOrderProfit());
    }
    @Test void reconciledPartialRefundAndFeeReturnUseNetComponents() {
        RentalOrder o=order(); benefit(o,"20", "0.320");
        assertEquals(new BigDecimal("116.360"), calculate(o).getOrderProfit());
    }
    @Test void legacyOrdersRetainExactResults() {
        assertEquals(new BigDecimal("96.680"), calculate(order()).getOrderProfit());
    }
}
