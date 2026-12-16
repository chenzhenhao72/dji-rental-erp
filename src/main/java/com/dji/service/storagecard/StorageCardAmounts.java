package com.dji.service.storagecard;

import lombok.Data;
import java.math.BigDecimal;

@Data
public class StorageCardAmounts {
    private BigDecimal salesAmount;
    private BigDecimal goodsCostAmount;
    private BigDecimal platformFeeAmount;
    private BigDecimal refundAmount;
    private BigDecimal platformFeeRefundAmount;
    private BigDecimal returnedGoodsCostAmount;
    private BigDecimal afterSaleCostAmount;
    private BigDecimal profitAmount;
    private boolean complete;
}
