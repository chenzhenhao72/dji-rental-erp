package com.dji.common.vo;

import com.dji.entity.BasePojo;
import lombok.Data;
import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
public class CashFlowVo extends BasePojo {
    @ApiModelProperty(value = "创建人", required = false)
    private String createUserName;

    @ApiModelProperty(value = "类型（1=入账 2=出账）", required = false)
    private Integer type;

    @ApiModelProperty(value = "金额", required = false)
    private BigDecimal amount;

    @ApiModelProperty(value = "发生时间", required = false)
    private LocalDateTime occurTime;

    @ApiModelProperty(value = "用途说明", required = false)
    private String description;

    @ApiModelProperty(value = "支付方式", required = false)
    private String payMethod;

    @ApiModelProperty(value = "账单号", required = false)
    private String billNo;

    @ApiModelProperty(value = "银行信息", required = false)
    private String bankInfo;

    private String historySourceSite;
    private String historySourceTable;
    private String historySourceId;
    private String historyImportBatchId;
    private String historySourceHash;

    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    public boolean isLegacyHistoryReadOnly() {
        return historySourceSite != null && !historySourceSite.trim().isEmpty();
    }
}
