package com.dji.service.sf;

/** 单票顺丰费用查询持久化后的终态，供批次统计使用。 */
public enum SfWaybillFeeAttemptResult {
    APPLIED, RETRY, MANUAL_REVIEW, SKIPPED, PERMISSION_DENIED
}
