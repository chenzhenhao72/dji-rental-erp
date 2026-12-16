package com.dji.common.vo.logisticsbill;

import lombok.Data;

import java.math.BigDecimal;

@Data
public class LogisticsBillSummaryVO {
    private BigDecimal totalAmount = BigDecimal.ZERO;
    private long applied;
    private long unmatched;
    private long conflict;
    private long manualReview;
}
