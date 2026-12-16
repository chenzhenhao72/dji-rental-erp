package com.dji.task;

import com.dji.common.util.RedisUtil;
import com.dji.service.OperationMetricsService;
import com.dji.service.sf.SfWaybillFeeSyncReport;
import com.dji.service.sf.SfWaybillFeeSyncService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 每小时受 Redis 锁保护地补齐顺丰在途订单的寄件成本。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SfWaybillFeeSyncTask {
    private static final String LOCK_KEY = "sf:waybill-fee-sync";
    private final SfWaybillFeeSyncService service;
    private final RedisUtil redisUtil;
    private final OperationMetricsService operationMetricsService;

    @Value("${sf.fee-sync.enabled:false}") private boolean enabled;

    @Scheduled(cron = "${sf.fee-sync.cron:0 40 * * * ?}", zone = "Asia/Shanghai")
    public void run() {
        if (!enabled || !redisUtil.tryLock(LOCK_KEY, 7200)) return;
        long started = System.currentTimeMillis();
        try {
            SfWaybillFeeSyncReport report = service.runOnce();
            boolean success = report.getPermissionDenied() == 0;
            operationMetricsService.recordTaskExecution("sfWaybillFeeSync", success,
                    System.currentTimeMillis() - started,
                    success ? null : "A1004: 顺丰费用查询接口未开通");
        } catch (Exception e) {
            log.error("顺丰费用补齐任务异常", e);
            operationMetricsService.recordTaskExecution("sfWaybillFeeSync", false,
                    System.currentTimeMillis() - started, e.getMessage());
        } finally {
            redisUtil.unlock(LOCK_KEY);
        }
    }
}
