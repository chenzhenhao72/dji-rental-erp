package com.dji.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

/** 私有追加式核算留痕，不写入通用操作日志的财务明细。 */
@Data
@TableName("storage_card_finance_audit")
public class StorageCardFinanceAudit {
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long orderId;
    private String action;
    private String beforeSnapshot;
    private String afterSnapshot;
    private String reason;
    private Long operatorId;
    private String operatorNameSnapshot;
    private LocalDateTime createdAt;
}
