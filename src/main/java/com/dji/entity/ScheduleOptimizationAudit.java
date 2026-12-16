package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("schedule_optimization_audit")
public class ScheduleOptimizationAudit extends BasePojo {
    private Long suggestionId;
    private String action;
    private Long rentalOrderId;
    private String beforeJson;
    private String afterJson;
    private String idempotencyKey;
}
