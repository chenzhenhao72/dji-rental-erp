package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 顺丰费用回填前后镜像，保证单批次可逆。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sf_fee_sync_change")
public class SfFeeSyncChange extends BasePojo {
    private String runId;
    private Long rentalOrderId;
    private Long feeQueryId;
    private String sourceType;
    private Long sourceRecordId;
    private Long billItemId;
    private BigDecimal beforeSendCost;
    private BigDecimal beforeOrderProfit;
    private BigDecimal afterSendCost;
    private BigDecimal afterOrderProfit;
    private LocalDateTime restoredAt;
}
