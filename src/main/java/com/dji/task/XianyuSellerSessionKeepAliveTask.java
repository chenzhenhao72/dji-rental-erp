package com.dji.task;

import com.dji.config.XianyuSellerProperties;
import com.dji.service.OperationMetricsService;
import com.dji.service.XianyuSellerAccountService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Cookie 独立身份心跳：不受卖家订单定时同步开关影响，默认每十五分钟读取一次店铺身份。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class XianyuSellerSessionKeepAliveTask {

    private final XianyuSellerProperties properties;
    private final XianyuSellerAccountService accountService;
    private final OperationMetricsService operationMetricsService;

    @Scheduled(cron = "${xianyu.seller.keep-alive-cron:0 */15 * * * ?}")
    public void run() {
        if (!properties.isEnabled() || !properties.isKeepAliveEnabled()) {
            return;
        }
        long start = System.currentTimeMillis();
        try {
            Map<String, Object> result = accountService.keepAliveConfiguredAccounts();
            int failed = number(result.get("failed"));
            operationMetricsService.recordTaskExecution("xianyuSellerSessionKeepAlive", failed == 0,
                    System.currentTimeMillis() - start, failed == 0 ? null : failed + " 个账号保活失败");
        } catch (Exception e) {
            log.error("闲鱼卖家 Cookie 保活任务失败: {}", e.getMessage());
            operationMetricsService.recordTaskExecution("xianyuSellerSessionKeepAlive", false,
                    System.currentTimeMillis() - start, e.getMessage());
        }
    }

    private static int number(Object value) {
        return value instanceof Number ? ((Number) value).intValue() : 0;
    }
}
