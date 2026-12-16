package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("schedule_optimization_run")
public class ScheduleOptimizationRun extends BasePojo {
    private String runId;
    private String status;
    private Integer scannedCount;
    private Integer suggestionCount;
    private Integer invalidatedCount;
    private String errorMessage;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
}
