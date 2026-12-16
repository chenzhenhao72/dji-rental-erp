package com.dji.service.sf;

import lombok.AllArgsConstructor;
import lombok.Data;

import java.math.BigDecimal;

/** 解析后的顺丰运单费用查询结果；金额仅在 {@link Outcome#SUCCESS} 时可用于回填。 */
@Data
@AllArgsConstructor
public class SfWaybillFeeResult {
    public enum Outcome { SUCCESS, RETRY, MANUAL_REVIEW, PERMISSION_DENIED }

    private Outcome outcome;
    private String waybillNo;
    private String sourceOrderId;
    private BigDecimal amount;
    private String feeDetailsJson;
    private String errorCode;
    private String errorMessage;
    private String rawResponse;
}
