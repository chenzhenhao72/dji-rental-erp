package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("schedule_optimization_notice")
public class ScheduleOptimizationNotice extends BasePojo {
    private Long suggestionId;
    private Long userId;
    private String basisHash;
    private LocalDateTime notifiedAt;
    private LocalDateTime readAt;
}
