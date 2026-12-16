package com.dji.service.storagecard;

import com.dji.entity.StorageCardAfterSale;
import com.dji.entity.StorageCardOrder;
import com.dji.entity.StorageCardOrderItem;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StorageCardAmountCalculatorTest {

    private final StorageCardAmountCalculator calculator = new StorageCardAmountCalculator();

    @Test
    void calculatesIndependentProfitFromSalesCostFreightAndShopFeeSnapshot() {
        StorageCardOrder order = new StorageCardOrder();
        order.setSalesAmount(new BigDecimal("80.000"));
        order.setShippingCost(new BigDecimal("3.000"));
        order.setPlatformFeeRate(new BigDecimal("0.016000"));
        order.setPlatformFeeRefundAmount(BigDecimal.ZERO);
        order.setRefundAmount(BigDecimal.ZERO);
        order.setReturnedGoodsCostAmount(BigDecimal.ZERO);
        order.setAfterSaleCostAmount(BigDecimal.ZERO);

        StorageCardOrderItem item = new StorageCardOrderItem();
        item.setQuantity(1);
        item.setUnitCost(new BigDecimal("50.000"));

        StorageCardAmounts amounts = calculator.calculate(order, Collections.singletonList(item),
                Collections.<StorageCardAfterSale>emptyList());

        assertEquals(new BigDecimal("1.280"), amounts.getPlatformFeeAmount());
        assertEquals(new BigDecimal("25.720"), amounts.getProfitAmount());
        assertEquals(true, amounts.isComplete());
    }

    @Test
    void leavesProfitUnconfirmedWhenAnyCostOrFeeRateIsMissing() {
        StorageCardOrder order = new StorageCardOrder();
        order.setSalesAmount(new BigDecimal("80.000"));
        order.setShippingCost(new BigDecimal("3.000"));
        order.setPlatformFeeRate(null);
        StorageCardOrderItem item = new StorageCardOrderItem();
        item.setQuantity(1);
        item.setUnitCost(null);

        StorageCardAmounts amounts = calculator.calculate(order, Arrays.asList(item),
                Collections.<StorageCardAfterSale>emptyList());

        assertEquals(false, amounts.isComplete());
        assertEquals(null, amounts.getProfitAmount());
    }

    @Test
    void appliesOnlyConfirmedAfterSaleAmountsAndDoesNotDoubleCountDrafts() {
        StorageCardOrder order = new StorageCardOrder();
        order.setSalesAmount(new BigDecimal("100.000"));
        order.setShippingCost(new BigDecimal("3.000"));
        order.setPlatformFeeRate(new BigDecimal("0.016000"));
        // The order-level values are summary caches, so cases remain the only calculation source.
        order.setPlatformFeeRefundAmount(new BigDecimal("0.160"));
        order.setRefundAmount(new BigDecimal("10.000"));
        order.setReturnedGoodsCostAmount(new BigDecimal("5.000"));
        order.setAfterSaleCostAmount(new BigDecimal("2.000"));
        StorageCardOrderItem item = new StorageCardOrderItem();
        item.setQuantity(1);
        item.setUnitCost(new BigDecimal("50.000"));
        StorageCardAfterSale confirmed = new StorageCardAfterSale();
        confirmed.setVerificationStatus("CONFIRMED");
        confirmed.setRefundAmount(new BigDecimal("10.000"));
        confirmed.setPlatformFeeRefundAmount(new BigDecimal("0.160"));
        confirmed.setReturnedGoodsCostAmount(new BigDecimal("5.000"));
        confirmed.setExtraCostAmount(new BigDecimal("2.000"));
        StorageCardAfterSale pending = new StorageCardAfterSale();
        pending.setVerificationStatus("PENDING");
        pending.setRefundAmount(new BigDecimal("999.000"));

        StorageCardAmounts amounts = calculator.calculate(order, Collections.singletonList(item),
                Arrays.asList(confirmed, pending));

        assertEquals(new BigDecimal("38.560"), amounts.getProfitAmount());
    }

    @Test
    void insuredFullReturnLeavesOnlyOriginalOutboundShippingAsCost() {
        StorageCardOrder order = new StorageCardOrder();
        order.setSalesAmount(new BigDecimal("80.000"));
        order.setShippingCost(new BigDecimal("3.000"));
        order.setPlatformFeeRate(new BigDecimal("0.016000"));
        StorageCardOrderItem item = new StorageCardOrderItem();
        item.setQuantity(1);
        item.setUnitCost(new BigDecimal("50.000"));
        StorageCardAfterSale partial = new StorageCardAfterSale();
        partial.setIssueType("REFUND");
        partial.setVerificationStatus("CONFIRMED");
        partial.setRefundAmount(new BigDecimal("10.000"));
        partial.setPlatformFeeRefundAmount(new BigDecimal("0.160"));
        partial.setReturnedGoodsCostAmount(new BigDecimal("5.000"));
        partial.setExtraCostAmount(new BigDecimal("2.000"));
        StorageCardAfterSale insuredReturn = new StorageCardAfterSale();
        insuredReturn.setIssueType("INSURED_RETURN");
        insuredReturn.setVerificationStatus("CONFIRMED");
        insuredReturn.setRefundAmount(new BigDecimal("80.000"));
        insuredReturn.setPlatformFeeRefundAmount(new BigDecimal("1.280"));
        insuredReturn.setReturnedGoodsCostAmount(new BigDecimal("50.000"));

        StorageCardAmounts amounts = calculator.calculate(order, Collections.singletonList(item),
                Arrays.asList(partial, insuredReturn));

        assertEquals(new BigDecimal("80.000"), amounts.getRefundAmount());
        assertEquals(new BigDecimal("1.280"), amounts.getPlatformFeeRefundAmount());
        assertEquals(new BigDecimal("50.000"), amounts.getReturnedGoodsCostAmount());
        assertEquals(new BigDecimal("0.000"), amounts.getAfterSaleCostAmount());
        assertEquals(new BigDecimal("-3.000"), amounts.getProfitAmount());
        assertEquals(true, amounts.isComplete());
    }

    @Test
    void insuredReturnProfitDoesNotDependOnMissingOriginalItemCostOrFeeSnapshot() {
        StorageCardOrder order = new StorageCardOrder();
        order.setSalesAmount(new BigDecimal("80.000"));
        order.setShippingCost(new BigDecimal("4.000"));
        StorageCardOrderItem item = new StorageCardOrderItem();
        item.setQuantity(1);
        StorageCardAfterSale insuredReturn = new StorageCardAfterSale();
        insuredReturn.setIssueType("INSURED_RETURN");
        insuredReturn.setVerificationStatus("CONFIRMED");
        insuredReturn.setRefundAmount(new BigDecimal("80.000"));

        StorageCardAmounts amounts = calculator.calculate(order, Collections.singletonList(item),
                Collections.singletonList(insuredReturn));

        assertEquals(new BigDecimal("-4.000"), amounts.getProfitAmount());
        assertEquals(true, amounts.isComplete());
    }

    @Test
    void voidedInsuredReturnRestoresOtherConfirmedAfterSaleCalculation() {
        StorageCardOrder order = new StorageCardOrder();
        order.setSalesAmount(new BigDecimal("80.000"));
        order.setShippingCost(new BigDecimal("3.000"));
        order.setPlatformFeeRate(new BigDecimal("0.016000"));
        StorageCardOrderItem item = new StorageCardOrderItem();
        item.setQuantity(1);
        item.setUnitCost(new BigDecimal("50.000"));
        StorageCardAfterSale partial = new StorageCardAfterSale();
        partial.setIssueType("REFUND"); partial.setVerificationStatus("CONFIRMED");
        partial.setRefundAmount(new BigDecimal("10.000"));
        partial.setPlatformFeeRefundAmount(new BigDecimal("0.160"));
        partial.setReturnedGoodsCostAmount(new BigDecimal("5.000"));
        partial.setExtraCostAmount(new BigDecimal("2.000"));
        StorageCardAfterSale voidedReturn = new StorageCardAfterSale();
        voidedReturn.setIssueType("INSURED_RETURN"); voidedReturn.setVerificationStatus("VOIDED");
        voidedReturn.setRefundAmount(BigDecimal.ZERO);

        StorageCardAmounts amounts = calculator.calculate(order, Collections.singletonList(item),
                Arrays.asList(partial, voidedReturn));

        assertEquals(new BigDecimal("10.000"), amounts.getRefundAmount());
        assertEquals(new BigDecimal("18.880"), amounts.getProfitAmount());
    }
}
