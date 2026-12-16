package com.dji.task;

import com.dji.service.OperationMetricsService;
import com.dji.service.XianyuOrderIngestService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class XianyuOrderIngestTask {

    private final XianyuOrderIngestService xianyuOrderIngestService;
    private final OperationMetricsService operationMetricsService;

    @Value("${xianyu.ingest-poll-enabled:true}")
    private boolean enabled;

    @Value("${xianyu.ingest-source:mtop}")
    private String ingestSource;

    @Scheduled(cron = "${xianyu.ingest-poll-cron:0 */10 * * * ?}")
    public void run() {
        // Mtop 由 XianyuSellerOrderSyncTask 统一完成“拉快照 + 转 ERP”，避免同 cron 双重拉取。
        if (!enabled || !"third-party".equalsIgnoreCase(ingestSource)) return;
        long start = System.currentTimeMillis();
        try {
            xianyuOrderIngestService.pollRecentPaid();
            operationMetricsService.recordTaskExecution("xianyuOrderIngest", true, System.currentTimeMillis() - start, null);
        } catch (Exception e) {
            log.error("闲鱼订单轮询入库失败", e);
            operationMetricsService.recordTaskExecution("xianyuOrderIngest", false, System.currentTimeMillis() - start, e.getMessage());
        }
    }
}
