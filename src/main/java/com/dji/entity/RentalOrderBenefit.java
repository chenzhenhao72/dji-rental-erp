package com.dji.entity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import java.math.BigDecimal;
import java.time.LocalDateTime;
@Data @EqualsAndHashCode(callSuper=true) @TableName("rental_order_benefit")
public class RentalOrderBenefit extends BasePojo {
    private Long sourceSnapshotId;
    private String sourceOrderNo;
    private Long accountId;
    private String itemId;
    private Long rentalOrderId;
    private Long lastRentalOrderId;
    private BigDecimal amount;
    private Long platformMerchantId;
    private BigDecimal platformFeeRate;
    private BigDecimal platformFee;
    private Long incomeUserId;
    private Long feeUserId;
    private BigDecimal refundAmount;
    private BigDecimal feeRefundAmount;
    private String reviewStatus;
    private String reviewReason;
    private String sourceFingerprint;
    private String reviewedFingerprint;
    private String reconciliationNote;
    private Long reviewedBy;
    private LocalDateTime reviewedAt;
    private Long version;
}
