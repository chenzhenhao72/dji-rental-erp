package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** 本地免押码生成请求：同时保存幂等状态、ERP业务意图和最终关联结果。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("niuniu_qrcode_request")
public class NiuniuQrCodeRequest extends BasePojo {
    private String requestKey;
    private Long niuniuAccountId;
    private String niuniuAccountName;
    private String payloadHash;
    private String status;
    private String resultBase64;
    private Long rentalOrderId;
    private BigDecimal depositAmount;
    private BigDecimal totalRentPrice;
    private LocalDate rentStartDate;
    private LocalDate rentEndDate;
    private Integer guaranteeDays;
    private String orderTitle;
    private String linkStatus;
    private String linkedExternalOrderNo;
    private LocalDateTime linkedAt;
    private String conflictReason;
}
