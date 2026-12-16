package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 物流费用标准明细；仅保存核算字段，不保存寄收件隐私信息。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("logistics_bill_item")
public class LogisticsBillItem extends BasePojo {
    private Long batchId;
    private String carrierCode;
    private String sourceType;
    private String sourceReference;
    private String sourceFingerprint;
    private Integer sourceRowNo;
    private String waybillNo;
    private LocalDateTime transactionTime;
    private String transactionType;
    private String paymentMethod;
    private BigDecimal totalAmount;
    private BigDecimal principalAmount;
    private BigDecimal giftAmount;
    private String cardSuffix;
    private String productType;
    private BigDecimal billedWeight;
    private Long rentalOrderId;
    private String rentalOrderNo;
    private String matchType;
    private String status;
    private String reasonCode;
    private String reasonMessage;
    private BigDecimal beforeSendCost;
    private BigDecimal beforeOrderProfit;
    private BigDecimal afterSendCost;
    private BigDecimal afterOrderProfit;
    private String sourcePayloadJson;
    private LocalDateTime appliedAt;
    private LocalDateTime rolledBackAt;
}
