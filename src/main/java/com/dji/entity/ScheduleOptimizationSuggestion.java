package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("schedule_optimization_suggestion")
public class ScheduleOptimizationSuggestion extends BasePojo {
    private String suggestionKey;
    private String basisHash;
    private String scanRunId;
    private String suggestionType;
    private String status;
    private Long rentalOrderId;
    private Long currentEquipmentId;
    private Long recommendedEquipmentId;
    private String reason;
    private String bestPlanJson;
    private String alternativesJson;
    private LocalDateTime detectedAt;
    private LocalDateTime lastSeenAt;
    private LocalDateTime appliedAt;
    private LocalDateTime ignoredAt;
    private LocalDateTime invalidatedAt;
    private Long handledBy;
}
