package com.dji.task;

import com.dji.config.XianguanjiaProperties;
import com.dji.entity.XianguanjiaAccount;
import com.dji.service.OperationMetricsService;
import com.dji.service.XianguanjiaAccountService;
import com.dji.service.XianguanjiaOrderSyncService;
import com.dji.service.IntegrationSyncHealthService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.context.event.EventListener;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.time.LocalDateTime;
import java.util.Date;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 闲管家订单定时同步（只拉取各店铺订单快照）。
 *
 * <p>与 {@link XianyuSellerOrderSyncTask} 结构一致：每个店铺独立 try/catch，
 * 单店铺失败不影响其它店铺；租赁订单由运营在台账中勾选并确认。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class XianguanjiaOrderSyncTask {

    private final XianguanjiaProperties properties;
    private final XianguanjiaAccountService accountService;
    private final XianguanjiaOrderSyncService orderSyncService;
    private final OperationMetricsService operationMetricsService;
    private final IntegrationSyncHealthService syncHealthService;
    private final TaskScheduler taskScheduler;
    private final AtomicBoolean running = new AtomicBoolean(false);

    @Scheduled(cron = "${xianguanjia.sync-cron:0 */10 * * * ?}")
    public void run() {
        run("SCHEDULED");
    }

    @EventListener(ApplicationReadyEvent.class)
    public void startupReconcile() {
        taskScheduler.schedule(() -> run("STARTUP"), new Date(System.currentTimeMillis() + properties.getStartupSyncDelayMs()));
    }

    private void run(String trigger) {
        LocalDateTime scheduled = LocalDateTime.now();
        if (!running.compareAndSet(false, true)) return;
        if (!properties.isEnabled() || !properties.isSyncEnabled()) {
            syncHealthService.record(IntegrationSyncHealthService.XIANGUANJIA, null, trigger, "SKIPPED", properties.isEnabled() && properties.isSyncEnabled(), false, false, scheduled, null, LocalDateTime.now(), 0, "闲管家模块或定时同步总开关已关闭");
            running.set(false);
            return;
        }
        List<XianguanjiaAccount> accounts = accountService.listEnabledSyncAccounts();
        if (accounts.isEmpty()) {
            log.debug("闲管家订单定时同步跳过：没有已启用且开启自动同步的店铺");
            syncHealthService.record(IntegrationSyncHealthService.XIANGUANJIA, null, trigger, "SKIPPED", true, false, false, scheduled, null, LocalDateTime.now(), 0, "没有已启用且开启定时同步的店铺");
            running.set(false);
            return;
        }
        log.info("闲管家订单定时同步开始（店铺数={}）", accounts.size());
        long aggregateStart = System.currentTimeMillis();
        int failures = 0;
        for (XianguanjiaAccount account : accounts) {
            long start = System.currentTimeMillis();
            String taskName = "xianguanjiaOrderSync:" + account.getName();
            try {
                Map<String, Object> result = orderSyncService.syncAccountSnapshots(account);
                if (!Boolean.TRUE.equals(result.get("success"))) {
                    throw new IllegalStateException(String.valueOf(result.get("message")));
                }
                operationMetricsService.recordTaskExecution(
                        taskName, true, System.currentTimeMillis() - start, null);
                syncHealthService.record(IntegrationSyncHealthService.XIANGUANJIA, account.getId(), trigger, "SUCCESS", true, true, true, scheduled, scheduled, LocalDateTime.now(), System.currentTimeMillis() - start, null);
            } catch (Exception e) {
                failures++;
                log.error("闲管家订单定时同步失败（店铺={}）: {}", account.getName(), e.getMessage());
                accountService.recordSyncResult(account.getId(), false, e.getMessage());
                operationMetricsService.recordTaskExecution(
                        taskName, false, System.currentTimeMillis() - start, e.getMessage());
                syncHealthService.record(IntegrationSyncHealthService.XIANGUANJIA, account.getId(), trigger, "FAILED", true, true, true, scheduled, scheduled, LocalDateTime.now(), System.currentTimeMillis() - start, e.getMessage());
            }
        }
        boolean aggregateSuccess = failures == 0;
        operationMetricsService.recordTaskExecution("xianguanjiaOrderSync:aggregate",
                aggregateSuccess, System.currentTimeMillis() - aggregateStart,
                aggregateSuccess ? null : failures + " 个店铺同步失败");
        log.info("闲管家订单定时同步完成（店铺数={}，失败数={}，耗时={}ms）",
                accounts.size(), failures, System.currentTimeMillis() - aggregateStart);
        syncHealthService.record(IntegrationSyncHealthService.XIANGUANJIA, null, trigger, aggregateSuccess ? "SUCCESS" : "PARTIAL", true, true, true, scheduled, scheduled, LocalDateTime.now(), System.currentTimeMillis() - aggregateStart, aggregateSuccess ? null : failures + " 个店铺同步失败");
        running.set(false);
    }
}
