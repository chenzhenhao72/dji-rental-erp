package com.dji.service.sf;

import lombok.Data;

/** 单次顺丰费用自动补齐的无隐私运行摘要。 */
@Data
public class SfWaybillFeeSyncReport {
    private String runId;
    private int scanned;
    private int queried;
    private int applied;
    private int retry;
    private int manualReview;
    private int skipped;
    private int permissionDenied;

    public void add(SfWaybillFeeAttemptResult value) {
        if (value == null) return;
        if (value == SfWaybillFeeAttemptResult.APPLIED) applied++;
        else if (value == SfWaybillFeeAttemptResult.RETRY) retry++;
        else if (value == SfWaybillFeeAttemptResult.MANUAL_REVIEW) manualReview++;
        else if (value == SfWaybillFeeAttemptResult.SKIPPED) skipped++;
        else if (value == SfWaybillFeeAttemptResult.PERMISSION_DENIED) permissionDenied++;
    }
}
