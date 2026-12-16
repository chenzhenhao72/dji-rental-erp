package com.dji.task;

import com.dji.service.LogisticsAutoAdvanceService;
import com.dji.service.OperationMetricsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class LogisticsAutoAdvanceTask {

    private final LogisticsAutoAdvanceService logisticsAutoAdvanceService;
    private final OperationMetricsService operationMetricsService;

    @Value("${logistics.auto-poll.enabled:true}")
    private boolean enabled;

    @Scheduled(cron = "${logistics.auto-poll.cron:0 */30 * * * ?}")
    public void run() {
        if (!enabled) return;
        long start = System.currentTimeMillis();
        try {
            logisticsAutoAdvanceService.pollAndHint();
            operationMetricsService.recordTaskExecution("logisticsAutoAdvance", true, System.currentTimeMillis() - start, null);
        } catch (Exception e) {
            log.error("物流自动推进任务失败", e);
            operationMetricsService.recordTaskExecution("logisticsAutoAdvance", false, System.currentTimeMillis() - start, e.getMessage());
        }
    }
}
