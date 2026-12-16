package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.entity.CashFlow;
import com.dji.entity.RentalOrder;
import com.dji.repository.CashFlowRepository;
import com.dji.security.DataScope;
import java.time.LocalDate;
import java.util.*;

/**
 * Read the physical ledgers once. An imported row is already a rental_order / cash_flow;
 * neither import mappings nor settled share archives are a second source of revenue.
 * Callers own their status/dimension filters; access and activity rules always apply.
 */
final class ReportingLedgerScope {
    private ReportingLedgerScope() {}

    static LambdaQueryWrapper<RentalOrder> orders() {
        LambdaQueryWrapper<RentalOrder> w = new LambdaQueryWrapper<RentalOrder>()
                .eq(RentalOrder::getDeleteStatus, false);
        DataScope.applyOrderOwnerScope(w);
        return w;
    }

    static LambdaQueryWrapper<CashFlow> cash(LocalDate start, LocalDate end) {
        LambdaQueryWrapper<CashFlow> w = new LambdaQueryWrapper<CashFlow>()
                .eq(CashFlow::getDeleteStatus, false);
        if (start != null) w.ge(CashFlow::getOccurTime, start.atStartOfDay());
        if (end != null) w.lt(CashFlow::getOccurTime, end.plusDays(1).atStartOfDay());
        DataScope.applyCashFlowOwnerScope(w);
        return w;
    }

    /** Retain payment proofs in the raw cash ledger, never recognize them twice in profit. */
    static List<CashFlow> recognizedCash(CashFlowRepository repository, PayrollAccountingService payroll,
                                         LambdaQueryWrapper<CashFlow> query) {
        Set<Long> proofs = payroll == null ? Collections.emptySet() : payroll.proofIds();
        List<CashFlow> rows = new ArrayList<>();
        for (CashFlow row : repository.selectList(query)) {
            if (!proofs.contains(row.getId())) rows.add(row);
        }
        return rows;
    }
}
