package com.dji.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** Immutable copy of a settlement that was completed on the legacy site. */
@Data
@TableName("legacy_history_settlement_archive")
public class LegacyHistorySettlementArchive {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String sourceSite;
    private String sourceTable;
    private String sourceId;
    private String sourceGroupId;
    private String sourceGroupName;
    private String month;
    private String status;
    private LocalDateTime settleTime;
    private String resultData;
    private Boolean missingDetail;
    private String missingReason;
    private String sourceHash;
    private String importBatchId;
    private LocalDateTime createdAt;
}
