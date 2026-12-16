package com.dji.task;

import com.dji.service.sf.SfShipmentReconcileService;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicBoolean;

@Component
@RequiredArgsConstructor
public class SfShipmentReconcileTask {
    private final SfShipmentReconcileService reconcileService;
    private final AtomicBoolean running = new AtomicBoolean(false);

    @Scheduled(cron = "${sf.shipment-reconcile-cron:0 * * * * ?}")
    public void run() {
        if (!running.compareAndSet(false, true)) return;
        try { reconcileService.reconcile(); }
        finally { running.set(false); }
    }
}
