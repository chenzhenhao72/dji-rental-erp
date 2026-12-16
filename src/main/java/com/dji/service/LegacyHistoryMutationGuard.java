package com.dji.service;

import com.dji.entity.CashFlow;
import com.dji.entity.RentalOrder;

/** Prevents imported historical ledger facts from entering current operational workflows. */
public final class LegacyHistoryMutationGuard {

    private LegacyHistoryMutationGuard() {
    }

    public static boolean isImported(String sourceSite) {
        return sourceSite != null && !sourceSite.trim().isEmpty();
    }

    public static void assertOrderMutable(RentalOrder order) {
        if (order != null && isImported(order.getHistorySourceSite())) {
            throw new IllegalStateException("旧站历史订单仅供查看");
        }
    }

    public static void assertCashFlowMutable(CashFlow flow) {
        if (flow != null && isImported(flow.getHistorySourceSite())) {
            throw new IllegalStateException("旧站历史流水仅供查看");
        }
    }
}
