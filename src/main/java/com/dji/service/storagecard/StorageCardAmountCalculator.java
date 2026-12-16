package com.dji.service.storagecard;

import com.dji.entity.StorageCardAfterSale;
import com.dji.entity.StorageCardOrder;
import com.dji.entity.StorageCardOrderItem;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/** 唯一存储卡核算入口，不调用租赁利润服务。 */
@Component
public class StorageCardAmountCalculator {
    private static final int SCALE = 3;
    private static final RoundingMode ROUNDING = RoundingMode.HALF_UP;

    public StorageCardAmounts calculate(StorageCardOrder order,
                                         List<StorageCardOrderItem> items,
                                         List<StorageCardAfterSale> afterSales) {
        StorageCardAmounts result = new StorageCardAmounts();
        BigDecimal zero = zero();
        BigDecimal sales = value(order.getSalesAmount());
        BigDecimal goodsCost = zero;
        boolean complete = order.getPlatformFeeRate() != null && order.getShippingCost() != null;
        for (StorageCardOrderItem item : items) {
            if (item.getUnitCost() == null || item.getQuantity() == null || item.getQuantity() < 1) {
                complete = false;
                continue;
            }
            goodsCost = goodsCost.add(item.getUnitCost().multiply(BigDecimal.valueOf(item.getQuantity())).setScale(SCALE, ROUNDING));
        }

        // Order-level values are denormalized display caches. Confirmed cases are the source of truth,
        // preventing the same verified refund from being counted both in the order cache and case row.
        BigDecimal refunds = zero;
        BigDecimal feeRefunds = zero;
        BigDecimal returnedCost = zero;
        BigDecimal afterSaleCost = zero;
        for (StorageCardAfterSale afterSale : afterSales) {
            if (!"CONFIRMED".equals(afterSale.getVerificationStatus())) continue;
            refunds = refunds.add(value(afterSale.getRefundAmount()));
            feeRefunds = feeRefunds.add(value(afterSale.getPlatformFeeRefundAmount()));
            returnedCost = returnedCost.add(value(afterSale.getReturnedGoodsCostAmount()));
            afterSaleCost = afterSaleCost.add(value(afterSale.getExtraCostAmount()));
        }

        BigDecimal platformFee = order.getPlatformFeeRate() == null ? null
                : sales.multiply(order.getPlatformFeeRate()).setScale(SCALE, ROUNDING);

        // An insured full return reverses the entire sale, item cost and shop fee.
        // Return postage is covered by the insurance, so the only remaining cost is
        // the original outbound shipping charge. Earlier partial cases stay in history
        // but are subsumed by this full-return accounting event.
        boolean insuredFullReturn = afterSales.stream().anyMatch(afterSale ->
                "INSURED_RETURN".equals(afterSale.getIssueType())
                        && "CONFIRMED".equals(afterSale.getVerificationStatus()));
        if (insuredFullReturn) {
            refunds = sales;
            feeRefunds = platformFee == null ? zero : platformFee;
            returnedCost = goodsCost;
            afterSaleCost = zero;
            result.setSalesAmount(sales.setScale(SCALE, ROUNDING));
            result.setGoodsCostAmount(goodsCost.setScale(SCALE, ROUNDING));
            result.setPlatformFeeAmount(platformFee);
            result.setRefundAmount(refunds.setScale(SCALE, ROUNDING));
            result.setPlatformFeeRefundAmount(feeRefunds.setScale(SCALE, ROUNDING));
            result.setReturnedGoodsCostAmount(returnedCost.setScale(SCALE, ROUNDING));
            result.setAfterSaleCostAmount(afterSaleCost);
            result.setComplete(order.getShippingCost() != null);
            if (order.getShippingCost() != null) {
                result.setProfitAmount(order.getShippingCost().negate().setScale(SCALE, ROUNDING));
            }
            return result;
        }

        result.setSalesAmount(sales.setScale(SCALE, ROUNDING));
        result.setGoodsCostAmount(goodsCost.setScale(SCALE, ROUNDING));
        result.setPlatformFeeAmount(platformFee);
        result.setRefundAmount(refunds.setScale(SCALE, ROUNDING));
        result.setPlatformFeeRefundAmount(feeRefunds.setScale(SCALE, ROUNDING));
        result.setReturnedGoodsCostAmount(returnedCost.setScale(SCALE, ROUNDING));
        result.setAfterSaleCostAmount(afterSaleCost.setScale(SCALE, ROUNDING));
        result.setComplete(complete);
        if (complete) {
            BigDecimal profit = sales.subtract(refunds).subtract(goodsCost).add(returnedCost)
                    .subtract(order.getShippingCost()).subtract(afterSaleCost)
                    .subtract(platformFee).add(feeRefunds).setScale(SCALE, ROUNDING);
            result.setProfitAmount(profit);
        }
        return result;
    }

    private static BigDecimal value(BigDecimal value) { return value == null ? zero() : value; }
    private static BigDecimal zero() { return BigDecimal.ZERO.setScale(SCALE, ROUNDING); }
}
