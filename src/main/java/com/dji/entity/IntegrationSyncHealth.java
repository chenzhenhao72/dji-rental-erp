package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/** Latest automatic-sync heartbeat for one integration/account. accountKey=0 is the module aggregate. */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("integration_sync_health")
public class IntegrationSyncHealth extends BasePojo {
    private String module;
    private Long accountKey;
    private String triggerType;
    private String status;
    private Boolean globalEnabled;
    private Boolean accountEnabled;
    private Boolean accountSyncEnabled;
    private LocalDateTime scheduledTime;
    private LocalDateTime startedTime;
    private LocalDateTime finishedTime;
    private Long durationMs;
    private String errorSummary;
}
