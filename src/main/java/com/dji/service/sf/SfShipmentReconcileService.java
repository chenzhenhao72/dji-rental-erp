package com.dji.service.sf;

import com.dji.entity.SfShipment;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class SfShipmentReconcileService {
    private final SfShipmentPersistenceService persistence;
    private final SfShipmentApiClient client;

    @Value("${sf.shipment-sandbox:false}") private boolean sandbox;
    @Value("${sf.shipment-reconcile-max-attempts:10}") private int maxAttempts;

    public void reconcile() {
        for (SfShipment candidate : persistence.reconcileCandidates(50)) {
            try {
                if ("CREATED".equals(candidate.getStatus())) {
                    persistence.retryTrackingFill(candidate.getId());
                    continue;
                }
                if ("RESERVED".equals(candidate.getStatus())) {
                    SfShipment submitting = persistence.markSubmitting(candidate.getId());
                    persistence.finishCreate(candidate.getId(), client.create(submitting, sandbox));
                    continue;
                }
                SfShipment counted = persistence.incrementVerifyAttempt(candidate.getId());
                if ("CANCEL_PENDING".equals(candidate.getStatus())
                        || "CANCEL_UNKNOWN".equals(candidate.getStatus())) {
                    persistence.finishCancel(candidate.getId(), client.cancel(candidate, sandbox));
                    continue;
                }
                SfApiResult result = client.search(candidate, sandbox);
                if ((result.getOutcome() == SfApiResult.Outcome.FAILED
                        || result.getOutcome() == SfApiResult.Outcome.UNKNOWN)
                        && counted.getVerifyAttempts() >= maxAttempts) {
                    persistence.markManualReview(candidate.getId(), result);
                } else if (result.getOutcome() == SfApiResult.Outcome.FAILED
                        || result.getOutcome() == SfApiResult.Outcome.UNKNOWN) {
                    persistence.keepVerifying(candidate.getId(), result);
                } else {
                    persistence.finishCreate(candidate.getId(), result);
                }
            } catch (Exception e) {
                log.warn("顺丰寄件核实暂未完成: shipmentId={}, type={}",
                        candidate.getId(), e.getClass().getSimpleName());
            }
        }
    }
}
