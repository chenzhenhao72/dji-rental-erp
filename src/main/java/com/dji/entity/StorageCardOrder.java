package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** 存储卡销售台账主记录，与租赁订单完全隔离。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("storage_card_order")
public class StorageCardOrder extends BasePojo {
    private String orderNo;
    private String externalOrderNo;
    private LocalDate businessDate;
    private Long platformId;
    private String platformName;
    private Long platformMerchantId;
    private String platformMerchantName;
    private String creatorNameSnapshot;
    private String customerName;
    private String customerMobile;
    private String customerAddress;
    private String remark;
    private BigDecimal salesAmount;
    private String fulfillmentMethod;
    private Long logisticsCompanyId;
    private String logisticsCompanyName;
    private String logisticsCompanyCode;
    private String trackingNo;
    private BigDecimal shippingCost;
    private BigDecimal platformFeeRate;
    private BigDecimal platformFeeAmount;
    private BigDecimal goodsCostAmount;
    private BigDecimal refundAmount;
    private BigDecimal platformFeeRefundAmount;
    private BigDecimal returnedGoodsCostAmount;
    private BigDecimal afterSaleCostAmount;
    private BigDecimal profitAmount;
    private String accountingStatus;
    private Long financialBasisVersion;
    private Long confirmedBasisVersion;
    private LocalDateTime accountedAt;
    private Long accountedBy;
    private String financeNote;
    private Long version;
    private String requestKey;
    private String requestPayloadHash;
}
