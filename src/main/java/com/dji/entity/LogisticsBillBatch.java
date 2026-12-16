package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** 一次物流账单导入的可审计批次。原始文件只计算摘要，不持久化。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("logistics_bill_batch")
public class LogisticsBillBatch extends BasePojo {
    private String batchNo;
    private String carrierCode;
    private String sourceType;
    private String originalFileName;
    private String fileSha256;
    private LocalDate statementStartDate;
    private LocalDate statementEndDate;
    private String status;
    private Integer totalCount;
    private Integer eligibleCount;
    private Integer unmatchedCount;
    private Integer conflictCount;
    private Integer excludedCount;
    private Integer appliedCount;
    private Integer manualReviewCount;
    private BigDecimal totalAmount;
    private LocalDateTime appliedAt;
    private LocalDateTime rolledBackAt;
}
