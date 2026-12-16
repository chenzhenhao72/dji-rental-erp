package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 售后过程与管理员确认金额；只有CONFIRMED记录进入独立利润计算。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("storage_card_after_sale")
public class StorageCardAfterSale extends BasePojo {
    private Long orderId;
    private Long itemId;
    private String issueType;
    private String issueDescription;
    private String returnTrackingNo;
    private BigDecimal refundAmount;
    private BigDecimal platformFeeRefundAmount;
    private BigDecimal returnedGoodsCostAmount;
    private BigDecimal extraCostAmount;
    private String verificationStatus;
    private String verificationNote;
    private Long verifiedBy;
    private LocalDateTime verifiedAt;
    private Long version;
}
