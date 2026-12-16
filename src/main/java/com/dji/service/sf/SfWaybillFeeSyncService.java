package com.dji.service.sf;

import com.dji.entity.SfWaybillFeeQuery;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class SfWaybillFeeSyncService {
    private final SfWaybillFeeSyncPersistence persistence;
    private final SfShipmentApiClient client;

    @Value("${sf.fee-sync.sandbox:false}") private boolean sandbox;
    @Value("${sf.fee-sync.max-batch:100}") private int maxBatch;
    @Value("${sf.fee-sync.min-interval-ms:1000}") private long minIntervalMs;

    public SfWaybillFeeSyncReport runOnce() {
        String runId = persistence.startRun();
        SfWaybillFeeSyncReport report = new SfWaybillFeeSyncReport();
        report.setRunId(runId);
        String finalStatus = "COMPLETED";
        try {
            if (persistence.isPermissionCircuitOpen()) {
                report.setPermissionDenied(1);
                finalStatus = "PERMISSION_DENIED";
                return report;
            }
            for (SfWaybillFeeQuery query : persistence.discoverAndClaimDue(Math.max(1, Math.min(100, maxBatch)))) {
                report.setScanned(report.getScanned() + 1);
                boolean bySfOrderId = hasText(query.getSfOrderId());
                String identifier = bySfOrderId ? query.getSfOrderId() : query.getWaybillNo();
                SfWaybillFeeResult result;
                try {
                    result = client.queryWaybillFee(identifier, bySfOrderId, query.getWaybillNo(),
                            query.getSfOrderId(), Boolean.TRUE.equals(query.getSenderPaymentConfirmed()), sandbox);
                } catch (SfApiTransportException e) {
                    // 费用查询是只读接口；通信超时不代表没有账单，交给持久化层按既有运单继续核实。
                    result = new SfWaybillFeeResult(SfWaybillFeeResult.Outcome.RETRY, query.getWaybillNo(),
                            query.getSfOrderId(), null, null, "TRANSPORT_PENDING",
                            "顺丰费用查询通信异常，结果待核实", null);
                }
                report.setQueried(report.getQueried() + 1);
                SfWaybillFeeAttemptResult outcome = persistence.finishAttempt(runId, query.getId(), result);
                report.add(outcome);
                if (outcome == SfWaybillFeeAttemptResult.PERMISSION_DENIED) {
                    finalStatus = "PERMISSION_DENIED";
                    break;
                }
                pause();
            }
        } catch (RuntimeException e) {
            finalStatus = "FAILED";
            throw e;
        } finally {
            persistence.finishRun(runId, finalStatus, report);
            log.info("顺丰费用补齐任务结束: runId={}, scanned={}, queried={}, applied={}, retry={}, manualReview={}, skipped={}, permissionDenied={}",
                    runId, report.getScanned(), report.getQueried(), report.getApplied(), report.getRetry(),
                    report.getManualReview(), report.getSkipped(), report.getPermissionDenied());
        }
        return report;
    }

    private void pause() {
        if (minIntervalMs <= 0) return;
        try { Thread.sleep(minIntervalMs); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException("顺丰费用查询任务被中断", e); }
    }

    private static boolean hasText(String value) { return value != null && !value.trim().isEmpty(); }
}
