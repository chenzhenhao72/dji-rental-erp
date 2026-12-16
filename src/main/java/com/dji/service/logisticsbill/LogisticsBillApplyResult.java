package com.dji.service.logisticsbill;

import lombok.Data;

@Data
public class LogisticsBillApplyResult {
    private int applied;
    private int skipped;
    private int rolledBack;
    private int manualReview;
}
