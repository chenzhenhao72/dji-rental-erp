package com.dji.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 其他资金流动 — 记录租赁以外的入账/出账流水。
 * <p>
 * 约定：订单内成本（快递费、免押码费、平台费、推广费）应记在订单字段上，
 * 不要再重复登记到资金流水，否则工作台「经营利润」会双重扣减。
 * </p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("cash_flow")
public class CashFlow extends BasePojo {

    /** 1=入账, 2=出账 */
    private Integer type;

    /** 金额 */
    private BigDecimal amount;

    /** 资金流动时间 */
    private LocalDateTime occurTime;

    /** 用途/来源说明 */
    private String description;

    /** 支付方式：WECHAT/ALIPAY/CASH/BANK */
    private String payMethod;

    /** 账单号 */
    private String billNo;

    /** 银行信息（当 payMethod=BANK 时必填，格式：银行名+卡号） */
    private String bankInfo;

    /** Provenance set only by the one-time history importer; normal API input is ignored. */
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    private String historySourceSite;
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    private String historySourceTable;
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    private String historySourceId;
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    private String historyImportBatchId;
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    private String historySourceHash;

    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    public boolean isLegacyHistoryReadOnly() {
        return historySourceSite != null && !historySourceSite.trim().isEmpty();
    }
}
