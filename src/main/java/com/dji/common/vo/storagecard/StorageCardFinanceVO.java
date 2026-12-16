package com.dji.common.vo.storagecard;

import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** 管理员专用财务响应，由独立接口和权限保护。 */
@Data
public class StorageCardFinanceVO {
    private String orderId;
    private Long version;
    private Long financialBasisVersion;
    private Long confirmedBasisVersion;
    private String accountingStatus;
    private BigDecimal salesAmount;
    private BigDecimal platformFeeRate;
    private BigDecimal platformFeeAmount;
    private BigDecimal goodsCostAmount;
    private BigDecimal refundAmount;
    private BigDecimal platformFeeRefundAmount;
    private BigDecimal returnedGoodsCostAmount;
    private BigDecimal afterSaleCostAmount;
    private BigDecimal shippingCost;
    private BigDecimal profitAmount;
    private LocalDateTime accountedAt;
    private String accountedBy;
    private String financeNote;
    private List<ItemCost> itemCosts = new ArrayList<>();
    private List<AfterSaleAmount> afterSales = new ArrayList<>();
    private List<AuditEntry> auditHistory = new ArrayList<>();
    @Data public static class ItemCost {
        private String itemId;
        private String productName;
        private String specification;
        private Integer quantity;
        private BigDecimal unitCost;
        private BigDecimal costAmount;
        private String costNote;
    }
    @Data public static class AfterSaleAmount {
        private String id;
        private String issueType;
        private String verificationStatus;
        private BigDecimal refundAmount;
        private BigDecimal platformFeeRefundAmount;
        private BigDecimal returnedGoodsCostAmount;
        private BigDecimal extraCostAmount;
        private String verificationNote;
        private Long version;
    }
    @Data public static class AuditEntry {
        private String id;
        private String action;
        private String beforeSnapshot;
        private String afterSnapshot;
        private String reason;
        private String operatorName;
        private LocalDateTime createdAt;
    }
}
