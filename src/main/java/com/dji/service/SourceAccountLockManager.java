package com.dji.service;

import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Serializes a source account's rebinding and rental conversion in this JVM.
 * The key includes source type so seller and Xianguanjia accounts remain independent.
 */
@Component
public class SourceAccountLockManager {
    private static final SourceAccountLockManager SHARED = new SourceAccountLockManager();
    private final ConcurrentHashMap<String, ReentrantLock> locks = new ConcurrentHashMap<>();

    public static SourceAccountLockManager shared() {
        return SHARED;
    }

    public <T> T withSellerLock(Long accountId, Supplier<T> action) {
        return withLock("XIANYU_SELLER", accountId, action);
    }

    public <T> T withXianguanjiaLock(Long accountId, Supplier<T> action) {
        return withLock("XIANGUANJIA", accountId, action);
    }

    private <T> T withLock(String sourceType, Long accountId, Supplier<T> action) {
        if (accountId == null) return action.get();
        ReentrantLock lock = locks.computeIfAbsent(sourceType + ':' + accountId, ignored -> new ReentrantLock());
        lock.lock();
        try {
            return action.get();
        } finally {
            lock.unlock();
        }
    }
}
