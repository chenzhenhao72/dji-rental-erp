package com.dji.common.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
public class NiuniuDashboardSnapshotVO {
    private Long niuniuAccountId;
    private BigDecimal score;
    private BigDecimal balanceScore;
    private BigDecimal faceScore;
    private BigDecimal contractScore;
    private LocalDateTime lastSuccessTime;
    private LocalDateTime lastAttemptTime;
    private String lastError;
    private boolean stale;
}
