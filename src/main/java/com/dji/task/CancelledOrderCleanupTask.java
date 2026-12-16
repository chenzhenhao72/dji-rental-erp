package com.dji.task;

import com.dji.service.CancelledOrderCleanupService;
import com.dji.service.OperationMetricsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

@Slf4j
@Component
@RequiredArgsConstructor
public class CancelledOrderCleanupTask {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final int BATCH_SIZE = 200;
    private static final DateTimeFormatter BATCH_FORMAT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final CancelledOrderCleanupService cleanupService;
    private final OperationMetricsService operationMetricsService;

    @Value("${order.cancelled-cleanup.enabled:true}")
    private boolean enabled;

    @Value("${order.cancelled-cleanup.grace-hours:24}")
    private long graceHours;

    @Scheduled(cron = "${order.cancelled-cleanup.cron:0 0 2 * * ?}", zone = "Asia/Shanghai")
    public void run() {
        if (!enabled) return;
        long startedAt = System.currentTimeMillis();
        LocalDateTime now = LocalDateTime.now(ZONE);
        LocalDateTime cutoff = now.minusHours(Math.max(0L, graceHours));
        String taskBatch = "SCHEDULED_" + now.format(BATCH_FORMAT);
        int total = 0;
        try {
            int cleaned;
            do {
                cleaned = cleanupService.cleanupBatch(cutoff, taskBatch, BATCH_SIZE);
                total += cleaned;
            } while (cleaned == BATCH_SIZE);
            log.info("已取消订单定时清理完成: batch={}, cutoff={}, cleaned={}", taskBatch, cutoff, total);
            operationMetricsService.recordTaskExecution(
                    "cancelledOrderCleanup", true, System.currentTimeMillis() - startedAt,
                    "cleaned=" + total);
        } catch (Exception e) {
            log.error("已取消订单定时清理失败: batch={}, cleaned={}", taskBatch, total, e);
            operationMetricsService.recordTaskExecution(
                    "cancelledOrderCleanup", false, System.currentTimeMillis() - startedAt, e.getMessage());
        }
    }
}
