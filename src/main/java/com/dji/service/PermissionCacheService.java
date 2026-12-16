package com.dji.service;

import com.dji.common.util.RedisUtil;
import com.dji.entity.Role;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class PermissionCacheService {

    private static final String AUTH_KEY_PREFIX = "USER_AUTHORITY:";
    private static final String STATUS_KEY_PREFIX = "USER_STATUS:";
    private static final String ROLE_KEY_PREFIX = "USER_ROLES:";
    private static final long TTL_SECONDS = 3600;

    private final RedisUtil redisUtil;
    private final ObjectMapper objectMapper;

    public void cachePermissions(Long userId, Set<String> permissions) {
        try {
            String json = objectMapper.writeValueAsString(permissions);
            redisUtil.set(AUTH_KEY_PREFIX + userId, json, TTL_SECONDS);
        } catch (Exception e) {
            log.warn("缓存权限失败, userId={}", userId, e);
        }
    }

    public Set<String> getCachedPermissions(Long userId) {
        try {
            String json = redisUtil.get(AUTH_KEY_PREFIX + userId);
            if (json == null) return null;
            return objectMapper.readValue(json, new TypeReference<Set<String>>() {});
        } catch (Exception e) {
            log.warn("读取权限缓存失败, userId={}", userId, e);
            return null;
        }
    }

    public void evictUser(Long userId) {
        redisUtil.delete(AUTH_KEY_PREFIX + userId);
    }

    public void clearAll() {
        Set<String> keys = redisUtil.keys(AUTH_KEY_PREFIX + "*");
        if (keys != null && !keys.isEmpty()) {
            redisUtil.delete(keys);
            log.info("已清除全部权限缓存, 共{}个key", keys.size());
        }
    }

    public void cacheUserStatus(Long userId, Boolean deleteStatus, Boolean status) {
        try {
            String json = "[" + deleteStatus + "," + status + "]";
            redisUtil.set(STATUS_KEY_PREFIX + userId, json, TTL_SECONDS);
        } catch (Exception e) {
            log.warn("缓存用户状态失败, userId={}", userId, e);
        }
    }

    public Boolean[] getCachedUserStatus(Long userId) {
        try {
            String json = redisUtil.get(STATUS_KEY_PREFIX + userId);
            if (json == null) return null;
            return objectMapper.readValue(json, Boolean[].class);
        } catch (Exception e) {
            log.warn("读取用户状态缓存失败, userId={}", userId, e);
            return null;
        }
    }

    public void evictUserStatus(Long userId) {
        redisUtil.delete(STATUS_KEY_PREFIX + userId);
    }

    public void cacheUserRoles(Long userId, List<Role> roles) {
        try {
            String json = objectMapper.writeValueAsString(roles);
            redisUtil.set(ROLE_KEY_PREFIX + userId, json, TTL_SECONDS);
        } catch (Exception e) {
            log.warn("缓存用户角色失败, userId={}", userId, e);
        }
    }

    public List<Role> getCachedUserRoles(Long userId) {
        try {
            String json = redisUtil.get(ROLE_KEY_PREFIX + userId);
            if (json == null) return null;
            return objectMapper.readValue(json, new TypeReference<List<Role>>() {});
        } catch (Exception e) {
            log.warn("读取用户角色缓存失败, userId={}", userId, e);
            return null;
        }
    }

    public void evictUserRoles(Long userId) {
        redisUtil.delete(ROLE_KEY_PREFIX + userId);
    }

    public void evictUserStatusRoles(Long userId) {
        redisUtil.delete(STATUS_KEY_PREFIX + userId);
        redisUtil.delete(ROLE_KEY_PREFIX + userId);
    }
}
