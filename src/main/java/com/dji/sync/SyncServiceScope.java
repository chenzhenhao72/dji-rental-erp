package com.dji.sync;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import java.util.*;

@Aspect @Component @Order(-100)
public class SyncServiceScope {
    private final boolean enabled;
    @Value("${erp.background-tasks.enabled:true}")
    private boolean backgroundTasksEnabled=true;
    private static final Set<String> ACCOUNTING = new HashSet<>(Arrays.asList("DashboardService","BiAnalyticsService"));
    private static final Set<String> ARCHIVES = new HashSet<>(Arrays.asList("RentalOrderService","EquipmentService","CashFlowService","CategoryService","AccessoryService","EquipmentSaleService"));
    private static final Set<String> READS = new HashSet<>(Arrays.asList("page","getById","detail","summary","getProfitDetail","getByOrderNo","listByEquipmentId","calcAndFillProfit"));
    public SyncServiceScope(@Value("${cross-site-sync.target.enabled:false}") boolean enabled) {this.enabled=enabled;}
    public static boolean accountingRead(String owner,String method) {
        if (ACCOUNTING.contains(owner)) return true;
        if (!ARCHIVES.contains(owner)) return false;
        return READS.contains(method) || ("list".equals(method) && !"EquipmentService".equals(owner));
    }
    @Around("execution(public * com.dji.service..*(..)) || execution(public * com.dji.task..*(..))")
    public Object scope(ProceedingJoinPoint call) throws Throwable {
        if(!backgroundTasksEnabled && call.getTarget().getClass().getName().startsWith("com.dji.task.")) return null;
        if(!enabled) return call.proceed();
        String owner=call.getTarget().getClass().getSimpleName().split("\\$",2)[0];
        try(SyncTargetContext.Scope ignored=SyncTargetContext.enter(!accountingRead(owner,call.getSignature().getName()))) {
            return call.proceed();
        }
    }
}
