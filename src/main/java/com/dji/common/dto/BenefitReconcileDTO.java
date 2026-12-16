package com.dji.common.dto;
import lombok.Data;
import java.math.BigDecimal;
@Data public class BenefitReconcileDTO {
    private Long expectedVersion;
    /** Cumulative confirmed values, not deltas: retries never double-refund. */
    private BigDecimal refundAmount;
    private BigDecimal feeRefundAmount;
    private String note;
}
