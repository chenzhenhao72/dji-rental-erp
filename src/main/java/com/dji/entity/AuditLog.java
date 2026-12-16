package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 通用操作审计日志（全系统）
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("audit_log")
public class AuditLog extends BasePojo {

    /** 模块名称，如 "分账管理"、"租赁订单"、"设备档案" */
    private String module;

    /** 操作类型，如 "新增"、"修改"、"删除"、"分账计算" */
    private String action;

    /** 操作目标，如 "订单 DEMO"、"设备 DJI-001" */
    private String target;

    /** 操作详情（JSON 或文本） */
    private String detail;

    /** 操作人名称 */
    private String operatorName;
}
