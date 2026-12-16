package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/** 单次顺丰费用补齐批次，用于运行报告与定向回滚。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sf_fee_sync_run")
public class SfFeeSyncRun extends BasePojo {
    private String runId;
    private String status;
    private Integer scannedCount;
    private Integer queriedCount;
    private Integer appliedCount;
    private Integer retryCount;
    private Integer manualReviewCount;
    private Integer skippedCount;
    private Integer permissionDeniedCount;
    private String errorMessage;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
}
