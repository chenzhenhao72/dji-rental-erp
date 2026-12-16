package com.dji.task;

import com.dji.service.OperationMetricsService;
import com.dji.service.ScheduleOptimizationCoordinator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
public class ScheduleOptimizationTask {
    private final ScheduleOptimizationCoordinator coordinator;
    private final OperationMetricsService metricsService;

    @Value("${schedule.optimization.scan-enabled:false}")
    private boolean enabled;

    @Scheduled(cron = "${schedule.optimization.cron:0 10 * * * ?}", zone = "Asia/Shanghai")
    public void run() {
        if (!enabled) return;
        long started = System.currentTimeMillis();
        try {
            Map<String, Object> report = coordinator.runLocked();
            boolean success = "SUCCESS".equals(report.get("status")) || "SKIPPED".equals(report.get("status"));
            metricsService.recordTaskExecution("scheduleOptimization", success,
                    System.currentTimeMillis() - started, success ? null : String.valueOf(report.get("error")));
        } catch (RuntimeException error) {
            log.error("排机优化检测失败", error);
            metricsService.recordTaskExecution("scheduleOptimization", false,
                    System.currentTimeMillis() - started, error.getMessage());
        }
    }
}
