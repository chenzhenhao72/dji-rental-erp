package com.dji.service;

import com.dji.common.util.RedisUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/** One lock entry point shared by the scheduler and the manual re-detection API. */
@Service
@RequiredArgsConstructor
public class ScheduleOptimizationCoordinator {
    private static final String LOCK_KEY = "equipment:schedule-optimization";
    private final ScheduleOptimizationService service;
    private final RedisUtil redisUtil;

    public Map<String, Object> runLocked() {
        if (!redisUtil.tryLock(LOCK_KEY, 7200)) {
            Map<String, Object> skipped = new LinkedHashMap<>();
            skipped.put("status", "SKIPPED");
            skipped.put("error", "已有排机优化检测正在执行");
            return skipped;
        }
        try {
            return service.runOnce();
        } finally {
            redisUtil.unlock(LOCK_KEY);
        }
    }
}
