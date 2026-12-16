package com.dji.service;

import com.dji.common.OrderProfitBreakdown;
import com.dji.entity.RentalOrder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderProfitCalculatorTest {

    @Mock
    private PlatformService platformService;
    @Mock
    private DepositPlatformService depositPlatformService;

    private OrderProfitCalculator calculator;

    @BeforeEach
    void setUp() {
        calculator = new OrderProfitCalculator(platformService, depositPlatformService);
    }

    @Test
    void calculatesProfitWithSnapshotRates() {
        RentalOrder order = new RentalOrder();
        order.setTotalRentalFee(new BigDecimal("1000.000"));
        order.setSendCost(new BigDecimal("30.000"));
        order.setDepositFeeRate(new BigDecimal("0.010")); // 10
        order.setPlatformFeeRate(new BigDecimal("0.032")); // 32
        order.setPromoterCommission(new BigDecimal("50.000"));

        OrderProfitBreakdown b = calculator.calculate(order);

        assertEquals(new BigDecimal("10.000"), b.getNiuniuCost());
        assertEquals(new BigDecimal("32.000"), b.getCashCost());
        assertEquals(new BigDecimal("878.000"), b.getOrderProfit());
        verifyNoInteractions(platformService, depositPlatformService);
    }

    @Test
    void derivesPromoterCommissionFromRateWhenMissing() {
        RentalOrder order = new RentalOrder();
        order.setTotalRentalFee(new BigDecimal("100.000"));
        order.setSendCost(BigDecimal.ZERO);
        order.setDepositFeeRate(BigDecimal.ZERO);
        order.setPlatformFeeRate(BigDecimal.ZERO);
        order.setPromoterCommissionRate(new BigDecimal("0.100"));

        OrderProfitBreakdown b = calculator.calculate(order);
        assertEquals(new BigDecimal("10.000"), b.getPromoterCommission());
        assertEquals(new BigDecimal("90.000"), b.getOrderProfit());
    }

    @Test
    void fillWritesBackOrderFields() {
        RentalOrder order = new RentalOrder();
        order.setTotalRentalFee(new BigDecimal("200.000"));
        order.setSendCost(new BigDecimal("20.000"));
        order.setDepositFeeRate(new BigDecimal("0.020"));
        order.setPlatformFeeRate(new BigDecimal("0.050"));

        calculator.fill(order);

        assertEquals(new BigDecimal("4.000"), order.getNiuniuCost());
        assertEquals(new BigDecimal("10.000"), order.getCashCost());
        assertEquals(new BigDecimal("166.000"), order.getOrderProfit());
        assertEquals(new BigDecimal("0.000"), order.getPromoterCommission());
    }

    @Test
    void zeroFeeProducesZeroServiceCosts() {
        RentalOrder order = new RentalOrder();
        order.setTotalRentalFee(BigDecimal.ZERO);
        order.setDepositFeeRate(new BigDecimal("0.030"));
        order.setPlatformFeeRate(new BigDecimal("0.030"));

        OrderProfitBreakdown b = calculator.calculate(order);
        assertEquals(new BigDecimal("0.000"), b.getNiuniuCost());
        assertEquals(new BigDecimal("0.000"), b.getCashCost());
        assertEquals(new BigDecimal("0.000"), b.getOrderProfit());
    }

    @Test
    void addsFixedPerOrderFeeToTheSavedPercentageFeeSnapshot() throws Exception {
        RentalOrder order = new RentalOrder();
        order.setTotalRentalFee(new BigDecimal("100.000"));
        order.setSendCost(BigDecimal.ZERO);
        order.setDepositFeeRate(new BigDecimal("0.0100"));
        order.setPlatformFeeRate(BigDecimal.ZERO);

        // Reflection keeps this regression executable before the new snapshot field exists,
        // so the RED run fails on missing behavior rather than a test compilation error.
        Field fixedFee = RentalOrder.class.getDeclaredField("depositFixedFee");
        fixedFee.setAccessible(true);
        fixedFee.set(order, new BigDecimal("1.500"));

        OrderProfitBreakdown breakdown = calculator.calculate(order);

        assertEquals(new BigDecimal("2.500"), breakdown.getNiuniuCost());
        assertEquals(new BigDecimal("97.500"), breakdown.getOrderProfit());
    }

    @Test
    void nullOrderReturnsEmptyBreakdown() {
        OrderProfitBreakdown b = calculator.calculate(null);
        assertEquals(new BigDecimal("0.000"), b.getOrderProfit());
    }
}
