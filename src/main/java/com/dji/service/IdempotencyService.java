package com.dji.service;

import com.dji.common.util.RedisUtil;
import com.dji.common.dto.RentalOrderDTO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 幂等性保护服务。
 * 利用 Redis 实现分布式幂等锁，防止重复提交。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IdempotencyService {

    private final RedisUtil redisUtil;

    /** 默认过期时间：60秒 */
    private static final long DEFAULT_TTL_SECONDS = 60;

    /**
     * 尝试获取幂等锁。
     * @param key 幂等标识（如 UUID）
     * @return true=可以继续处理请求，false=重复请求（已在处理中或已处理）
     */
    public boolean tryLock(String key) {
        if (key == null || key.isEmpty()) {
            return true; // 没有 key 就不做幂等检查
        }
        try {
            boolean success = redisUtil.tryLock("IDEMPOTENT:" + key, DEFAULT_TTL_SECONDS);
            if (!success) {
                log.info("[幂等] 重复请求被拦截，key={}", key);
            }
            return success;
        } catch (Exception e) {
            log.warn("[幂等] Redis 不可用，降级放行 key={}", key, e);
            return true;
        }
    }

    /**
     * 尝试获取幂等锁（自定义过期时间）。
     * @param key 幂等标识
     * @param ttlSeconds 过期秒数
     * @return true=可以继续处理，false=重复请求
     */
    public boolean tryLock(String key, long ttlSeconds) {
        if (key == null || key.isEmpty()) {
            return true;
        }
        try {
            boolean success = redisUtil.tryLock("IDEMPOTENT:" + key, ttlSeconds);
            if (!success) {
                log.info("[幂等] 重复请求被拦截，key={}，ttl={}s", key, ttlSeconds);
            }
            return success;
        } catch (Exception e) {
            log.warn("[幂等] Redis 不可用，降级放行 key={}", key, e);
            return true;
        }
    }

    /** 失败时立即释放短锁，数据库唯一键负责最终幂等，避免失败请求被无意义阻塞 60 秒。 */
    public void unlock(String key) {
        if (key == null || key.trim().isEmpty()) return;
        try {
            redisUtil.unlock("IDEMPOTENT:" + key);
        } catch (Exception e) {
            log.warn("[幂等] 释放短锁失败，交由 TTL 回收 key={}", key, e);
        }
    }

    /** 对影响订单结果的完整公开下单载荷做稳定摘要（不包含幂等键本身）。 */
    public String payloadHash(RentalOrderDTO dto) {
        StringBuilder value = new StringBuilder(512);
        append(value, dto.getEquipmentId());
        append(value, dto.getEquipmentName());
        append(value, dto.getCustomerName());
        append(value, dto.getCustomerMobile());
        append(value, dto.getCustomerIdCard());
        append(value, dto.getStartDate());
        append(value, dto.getEndDate());
        append(value, dto.getRentalDays());
        append(value, dto.getSendCost());
        append(value, dto.getDepositType());
        append(value, dto.getPickupMethod());
        append(value, dto.getSendEstimateDays());
        append(value, dto.getReturnEstimateDays());
        append(value, dto.getPromoterCode());
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(value.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte b : bytes) hex.append(String.format("%02x", b & 0xff));
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("当前 JRE 不支持 SHA-256", e);
        }
    }

    private static void append(StringBuilder out, Object value) {
        String text = value == null ? "<null>" : String.valueOf(value);
        out.append(text.length()).append(':').append(text).append('|');
    }
}
