package com.dji.common.util;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Redis 工具类。
 * 提供常用的 Redis 操作，支持默认过期时间（1分钟）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RedisUtil {

    private final StringRedisTemplate redis;

    /** 默认过期时间：1分钟 */
    private static final long DEFAULT_TTL_SECONDS = 60;

    // ═══════════════════════════════════════════════
    //  锁相关
    // ═══════════════════════════════════════════════

    /**
     * 尝试获取锁（默认60秒过期）
     * @param key 锁的标识
     * @return true=获取成功，false=已被占用
     */
    public boolean tryLock(String key) {
        return tryLock(key, DEFAULT_TTL_SECONDS);
    }

    /**
     * 尝试获取锁（自定义过期时间）
     * @param key 锁的标识
     * @param ttlSeconds 过期秒数
     * @return true=获取成功，false=已被占用
     */
    public boolean tryLock(String key, long ttlSeconds) {
        if (key == null || key.isEmpty()) {
            return true;
        }
        Boolean success = redis.opsForValue()
                .setIfAbsent("LOCK:" + key, "1", ttlSeconds, TimeUnit.SECONDS);
        return Boolean.TRUE.equals(success);
    }

    /**
     * 释放锁
     * @param key 锁的标识
     */
    public void unlock(String key) {
        if (key != null && !key.isEmpty()) {
            redis.delete("LOCK:" + key);
        }
    }

    // ═══════════════════════════════════════════════
    //  幂等key
    // ═══════════════════════════════════════════════

    /**
     * 检查幂等key是否存在（默认60秒过期）
     * @param key 幂等标识
     * @return true=可以继续，false=重复请求
     */
    public boolean tryIdempotent(String key) {
        return tryLock(key, DEFAULT_TTL_SECONDS);
    }

    /**
     * 检查幂等key是否存在（自定义过期时间）
     * @param key 幂等标识
     * @param ttlSeconds 过期秒数
     * @return true=可以继续，false=重复请求
     */
    public boolean tryIdempotent(String key, long ttlSeconds) {
        return tryLock(key, ttlSeconds);
    }

    // ═══════════════════════════════════════════════
    //  字符串操作
    // ═══════════════════════════════════════════════

    /**
     * 设置字符串值（默认60秒过期）
     * @param key 键
     * @param value 值
     */
    public void set(String key, String value) {
        set(key, value, DEFAULT_TTL_SECONDS);
    }

    /**
     * 设置字符串值（自定义过期时间）
     * @param key 键
     * @param value 值
     * @param ttlSeconds 过期秒数
     */
    public void set(String key, String value, long ttlSeconds) {
        redis.opsForValue().set(key, value, ttlSeconds, TimeUnit.SECONDS);
    }

    /**
     * 设置字符串值（无限期）
     * @param key 键
     * @param value 值
     */
    public void setForever(String key, String value) {
        redis.opsForValue().set(key, value);
    }

    /**
     * 获取字符串值
     * @param key 键
     * @return 值，不存在返回null
     */
    public String get(String key) {
        return redis.opsForValue().get(key);
    }

    /**
     * 删除键
     * @param key 键
     */
    public void delete(String key) {
        redis.delete(key);
    }

    /**
     * 判断键是否存在
     * @param key 键
     * @return true=存在，false=不存在
     */
    public boolean exists(String key) {
        return Boolean.TRUE.equals(redis.hasKey(key));
    }

    /**
     * 查找匹配的所有键
     * @param pattern 通配符，如 "USER:*"
     * @return 匹配的键集合
     */
    public Set<String> keys(String pattern) {
        return redis.keys(pattern);
    }

    /**
     * 批量删除键
     * @param keys 键集合
     */
    public void delete(Set<String> keys) {
        if (keys != null && !keys.isEmpty()) {
            redis.delete(keys);
        }
    }

    // ═══════════════════════════════════════════════
    //  计数器
    // ═══════════════════════════════════════════════

    /**
     * 自增计数（默认60秒过期）
     * @param key 键
     * @return 当前计数值
     */
    public long increment(String key) {
        return increment(key, DEFAULT_TTL_SECONDS);
    }

    /**
     * 自增计数（自定义过期时间，首次从1开始）
     * @param key 键
     * @param ttlSeconds 过期秒数
     * @return 当前计数值
     */
    public long increment(String key, long ttlSeconds) {
        Long val = redis.opsForValue().increment(key);
        if (val != null && val == 1L) {
            redis.expire(key, ttlSeconds, TimeUnit.SECONDS);
        }
        return val != null ? val : 0;
    }
}