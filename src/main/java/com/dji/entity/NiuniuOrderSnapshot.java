package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("niuniu_order_snapshot")
public class NiuniuOrderSnapshot extends BasePojo {

    @Version
    private Integer version;

    private Long niuniuAccountId;
    private String niuniuAccountName;
    private Long depositPlatformMerchantId;
    private String depositPlatformMerchantName;
    private String externalId;
    private String externalUserId;
    private String externalOrderNo;
    private String orderTitle;
    private BigDecimal depositAmount;
    private BigDecimal totalRentPrice;
    private BigDecimal deductedAmount;
    private Integer dayNum;
    private String rentStartTime;
    private String rentEndTime;
    private Integer externalStatus;
    private String completionState;
    private Integer externalOrderStatus;
    private String customerName;
    private String customerMobileMasked;
    private String customerAlipayMobileMasked;
    private String customerIdCardMasked;
    private String customerGender;
    /** detailFreezeOrder verified profile values; legacy masked fields remain for old clients. */
    private String customerMobile;
    private String customerAlipayMobile;
    private String customerIdCard;
    private String receiverName;
    private String receiverMobile;
    private String receiverAddress;
    private LocalDateTime detailSyncTime;
    private String detailSyncStatus;
    private String detailSyncError;
    private String guaranteeStartTime;
    private String guaranteeEndTime;
    private Integer elapsedDays;
    private Integer paidStatus;
    private Integer faceCertifiedStatus;
    private Integer tradeType;
    private Long rentalOrderId;
    private String sourceCreateTime;
    private String sourcePayTime;
    private LocalDateTime lastSyncTime;
    private Boolean sharedRiskFlag;
    private Boolean deepRiskFlag;
    private String riskLevel;
    private String riskSummary;
    private LocalDateTime riskCheckedAt;
    private LocalDateTime riskLastAttemptAt;
    private String riskCheckError;

    @TableField(exist = false)
    private String rentalOrderNo;

    @TableField(exist = false)
    private String equipmentName;
}
