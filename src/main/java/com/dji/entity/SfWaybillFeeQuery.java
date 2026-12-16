package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 顺丰运单费用查询及本地回填状态。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sf_waybill_fee_query")
public class SfWaybillFeeQuery extends BasePojo {
    private Long rentalOrderId;
    private String waybillNo;
    private String environment;
    private String sfOrderId;
    private String status;
    private Integer queryCount;
    private LocalDateTime firstQueuedAt;
    private LocalDateTime lastAttemptAt;
    private LocalDateTime nextQueryAt;
    private LocalDateTime deliveredObservedAt;
    private String lastResponseJson;
    private String feeDetailsJson;
    private BigDecimal calculatedAmount;
    private String errorCode;
    private String errorMessage;
    private LocalDateTime appliedAt;
    private Boolean senderPaymentConfirmed;
}
