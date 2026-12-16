package com.dji.task;

import com.dji.config.XianyuSellerProperties;
import com.dji.entity.XianyuSellerAccount;
import com.dji.service.OperationMetricsService;
import com.dji.service.XianyuSellerAccountService;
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
 * 闲鱼卖家订单定时同步（只读拉取卖家中心，幂等写入本地快照表）。
 *
 * <p>支持多账号：每次运行依次遍历所有 enabled=true 且 syncEnabled=true 的账号，
 * 各自独立增量同步；单个账号异常不影响其他账号继续同步。
 * 租赁订单必须在来源订单台账中勾选并确认，定时任务只维护快照。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class XianyuSellerOrderSyncTask {

    private final XianyuSellerProperties properties;
    private final XianyuSellerAccountService accountService;
    private final OperationMetricsService operationMetricsService;
    private final IntegrationSyncHealthService syncHealthService;
    private final TaskScheduler taskScheduler;
    private final AtomicBoolean running = new AtomicBoolean(false);

    @Scheduled(cron = "${xianyu.seller.sync-cron:0 */10 * * * ?}")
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
        // 模块/全局总开关来自部署配置；账号级 syncEnabled 再决定具体同步范围。
        if (!properties.isEnabled() || !properties.isSyncEnabled()) {
            syncHealthService.record(IntegrationSyncHealthService.XIANYU_SELLER, null, trigger, "SKIPPED", properties.isEnabled() && properties.isSyncEnabled(), false, false, scheduled, null, LocalDateTime.now(), 0, "卖家订单模块或定时同步总开关已关闭");
            running.set(false);
            return;
        }
        List<XianyuSellerAccount> accounts = accountService.listEnabledSyncAccounts();
        if (accounts.isEmpty()) {
            syncHealthService.record(IntegrationSyncHealthService.XIANYU_SELLER, null, trigger, "SKIPPED", true, false, false, scheduled, null, LocalDateTime.now(), 0, "没有已启用且开启定时同步的卖家账号");
            running.set(false);
            return;
        }
        long aggregateStart = System.currentTimeMillis();
        int failures = 0;
        for (XianyuSellerAccount account : accounts) {
            long start = System.currentTimeMillis();
            String taskName = "xianyuSellerOrderSync:" + account.getName();
            try {
                // 手动和定时任务统一经过账号服务的 per-account 锁与身份校验。
                Map<String, Object> result = accountService.sync(account.getId());
                if (!Boolean.TRUE.equals(result.get("success"))) {
                    throw new IllegalStateException(String.valueOf(result.get("message")));
                }
                operationMetricsService.recordTaskExecution(
                        taskName, true, System.currentTimeMillis() - start, null);
                syncHealthService.record(IntegrationSyncHealthService.XIANYU_SELLER, account.getId(), trigger, "SUCCESS", true, true, true, scheduled, scheduled, LocalDateTime.now(), System.currentTimeMillis() - start, null);
            } catch (Exception e) {
                failures++;
                log.error("闲鱼卖家订单定时同步失败（账号={}）: {}", account.getName(), e.getMessage());
                accountService.recordSyncResult(account.getId(), false, e.getMessage());
                operationMetricsService.recordTaskExecution(
                        taskName, false, System.currentTimeMillis() - start, e.getMessage());
                syncHealthService.record(IntegrationSyncHealthService.XIANYU_SELLER, account.getId(), trigger, "FAILED", true, true, true, scheduled, scheduled, LocalDateTime.now(), System.currentTimeMillis() - start, e.getMessage());
            }
        }
        boolean aggregateSuccess = failures == 0;
        operationMetricsService.recordTaskExecution("xianyuSellerOrderSync:aggregate",
                aggregateSuccess, System.currentTimeMillis() - aggregateStart,
                aggregateSuccess ? null : failures + " 个账号同步失败");
        syncHealthService.record(IntegrationSyncHealthService.XIANYU_SELLER, null, trigger, aggregateSuccess ? "SUCCESS" : "PARTIAL", true, true, true, scheduled, scheduled, LocalDateTime.now(), System.currentTimeMillis() - aggregateStart, aggregateSuccess ? null : failures + " 个账号同步失败");
        running.set(false);
    }
}
