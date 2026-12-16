package com.dji.task;

import com.dji.config.NiuniuProperties;
import com.dji.service.OperationMetricsService;
import com.dji.service.NiuniuOrderService;
import com.dji.service.NiuniuAccountConfigService;
import com.dji.service.IntegrationSyncHealthService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.context.event.EventListener;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;
import java.time.LocalDateTime;
import java.util.Date;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
@Component
@RequiredArgsConstructor
public class NiuniuOrderSyncTask {

    private final NiuniuProperties properties;
    private final NiuniuOrderService orderService;
    private final NiuniuAccountConfigService accountConfigService;
    private final OperationMetricsService operationMetricsService;
    private final IntegrationSyncHealthService syncHealthService;
    private final TaskScheduler taskScheduler;
    private final AtomicBoolean running = new AtomicBoolean(false);

    @Scheduled(cron = "${niuniu.sync-cron:0 */5 * * * ?}")
    public void run() {
        run("SCHEDULED");
    }

    @EventListener(ApplicationReadyEvent.class)
    public void startupReconcile() {
        taskScheduler.schedule(() -> run("STARTUP"), new Date(System.currentTimeMillis() + properties.getStartupSyncDelayMs()));
    }

    private void run(String trigger) {
        LocalDateTime scheduled = LocalDateTime.now();
        if (!running.compareAndSet(false, true)) {
            log.info("牛牛免押订单自动同步跳过：已有任务运行中，trigger={}", trigger);
            return;
        }
        if (!properties.isSyncEnabled() || !accountConfigService.isConfigured()) {
            syncHealthService.record(IntegrationSyncHealthService.NIUNIU, null, trigger, "SKIPPED",
                    properties.isSyncEnabled(), accountConfigService.isConfigured(), true, scheduled, null, LocalDateTime.now(), 0,
                    properties.isSyncEnabled() ? "没有已启用且已配置的牛牛账号" : "生产总开关 NIUNIU_SYNC_ENABLED=false");
            log.info("牛牛免押订单自动同步跳过：syncEnabled={} configured={} trigger={}", properties.isSyncEnabled(), accountConfigService.isConfigured(), trigger);
            running.set(false);
            return;
        }
        long start = System.currentTimeMillis();
        try {
            com.dji.common.vo.NiuniuSyncResultVO result = orderService.syncOrders();
            for (com.dji.common.vo.NiuniuSyncResultVO.AccountResult one : result.getAccounts()) {
                syncHealthService.record(IntegrationSyncHealthService.NIUNIU, one.getAccountId(), trigger, one.getStatus(), true, true, true,
                        scheduled, scheduled, LocalDateTime.now(), System.currentTimeMillis() - start, one.getError());
            }
            syncHealthService.record(IntegrationSyncHealthService.NIUNIU, null, trigger, result.getStatus(), true, true, true,
                    scheduled, scheduled, LocalDateTime.now(), System.currentTimeMillis() - start, null);
            log.info("牛牛免押订单自动同步完成：trigger={} status={} fetched={} inserted={} updated={}", trigger, result.getStatus(), result.getFetched(), result.getInserted(), result.getUpdated());
            operationMetricsService.recordTaskExecution(
                    "niuniuOrderSync", true, System.currentTimeMillis() - start, null);
        } catch (Exception e) {
            log.error("牛牛免押订单定时同步失败: {}", e.getMessage());
            operationMetricsService.recordTaskExecution(
                    "niuniuOrderSync", false, System.currentTimeMillis() - start, e.getMessage());
            syncHealthService.record(IntegrationSyncHealthService.NIUNIU, null, trigger, "FAILED", true, true, true,
                    scheduled, scheduled, LocalDateTime.now(), System.currentTimeMillis() - start, e.getMessage());
        } finally {
            running.set(false);
        }
    }

    @Scheduled(fixedDelayString = "${niuniu.risk-refresh-ms:1800000}", initialDelayString = "${niuniu.risk-initial-delay-ms:30000}")
    public void refreshRiskCache() {
        if (!properties.isRiskSyncEnabled() || !accountConfigService.isConfigured()) return;
        long start = System.currentTimeMillis();
        try {
            int refreshed = orderService.refreshRiskCache();
            log.info("牛牛租赁风险缓存刷新完成: refreshed={}", refreshed);
            operationMetricsService.recordTaskExecution(
                    "niuniuRiskSync", true, System.currentTimeMillis() - start, null);
        } catch (Exception e) {
            log.error("牛牛租赁风险缓存刷新失败: {}", e.getMessage());
            operationMetricsService.recordTaskExecution(
                    "niuniuRiskSync", false, System.currentTimeMillis() - start, e.getMessage());
        }
    }
}
