package com.dji.common.vo;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class IntegrationSyncHealthVO {
    private String module;
    private Long accountId;
    private boolean globalEnabled;
    private boolean accountEnabled;
    private boolean accountSyncEnabled;
    private int cadenceMinutes;
    private LocalDateTime lastScheduledTime;
    private LocalDateTime lastStartedTime;
    private LocalDateTime lastFinishedTime;
    private LocalDateTime nextExpectedTime;
    private String status;
    private boolean delayed;
    private String errorSummary;
    private String triggerType;
    private Long durationMs;
}
