package com.dji.common.vo;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class NiuniuModuleStatusVO {
    private Long niuniuAccountId;
    private String niuniuAccountName;
    private Long accountCount;
    private boolean configured;
    private boolean scheduledSyncEnabled;
    private Long totalOrders;
    private Long linkedOrders;
    private Long unlinkedOrders;
    private LocalDateTime lastSyncTime;
}
