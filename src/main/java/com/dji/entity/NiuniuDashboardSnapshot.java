package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** Per-account cached result of the remote Niuniu dashboard balance request. */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("niuniu_dashboard_snapshot")
public class NiuniuDashboardSnapshot extends BasePojo {

    @Version
    private Integer version;

    private Long niuniuAccountId;
    private String payloadJson;
    private BigDecimal score;
    private BigDecimal balanceScore;
    private BigDecimal faceScore;
    private BigDecimal contractScore;
    private LocalDateTime lastSuccessTime;
    private LocalDateTime lastAttemptTime;
    private String lastError;
}
