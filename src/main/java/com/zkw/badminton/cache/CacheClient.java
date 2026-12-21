package com.zkw.badminton.cache;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Collections;
import java.util.UUID;
import java.util.function.Function;

/**
 * 通用缓存组件 CacheClient：
 * 1. 空值占位防缓存穿透（queryWithPassThrough）
 * 2. 互斥锁重建防缓存击穿（queryWithMutex，双重检查 + token 校验 Lua 释放锁）
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CacheClient {

    private static final String EMPTY_PLACEHOLDER = "";
    private static final int MAX_MUTEX_RETRY = 20;
    private static final long MUTEX_RETRY_SLEEP_MS = 50L;

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;
    private final DefaultRedisScript<Long> unlockScript;

    public void set(String key, Object value, Duration ttl) {
        try {
            stringRedisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(value), ttl);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Serialize cache value failed for key=" + key, e);
        }
    }

    public <R, ID> R queryWithPassThrough(
            String keyPrefix,
            ID id,
            Class<R> type,
            Function<ID, R> dbFallback,
            Duration ttl,
            Duration nullTtl) {
        String key = keyPrefix + id;
        String json = stringRedisTemplate.opsForValue().get(key);
        if (json != null) {
            return EMPTY_PLACEHOLDER.equals(json) ? null : deserialize(json, type);
        }

        R dbValue = dbFallback.apply(id);
        if (dbValue == null) {
            stringRedisTemplate.opsForValue().set(key, EMPTY_PLACEHOLDER, nullTtl);
            return null;
        }
        set(key, dbValue, ttl);
        return dbValue;
    }

    public <R, ID> R queryWithMutex(
            String keyPrefix,
            String lockPrefix,
            ID id,
            Class<R> type,
            Function<ID, R> dbFallback,
            Duration ttl,
            Duration nullTtl,
            Duration lockTtl) {
        String key = keyPrefix + id;
        String lockKey = lockPrefix + id;

        for (int attempt = 0; attempt < MAX_MUTEX_RETRY; attempt++) {
            String json = stringRedisTemplate.opsForValue().get(key);
            if (json != null) {
                return EMPTY_PLACEHOLDER.equals(json) ? null : deserialize(json, type);
            }

            String token = UUID.randomUUID().toString();
            Boolean locked = stringRedisTemplate.opsForValue().setIfAbsent(lockKey, token, lockTtl);
            if (Boolean.TRUE.equals(locked)) {
                try {
                    // Double-check cache after acquiring mutex
                    String retryJson = stringRedisTemplate.opsForValue().get(key);
                    if (retryJson != null) {
                        return EMPTY_PLACEHOLDER.equals(retryJson) ? null : deserialize(retryJson, type);
                    }
                    R dbValue = dbFallback.apply(id);
                    if (dbValue == null) {
                        stringRedisTemplate.opsForValue().set(key, EMPTY_PLACEHOLDER, nullTtl);
                        return null;
                    }
                    set(key, dbValue, ttl);
                    return dbValue;
                } finally {
                    unlock(lockKey, token);
                }
            }

            try {
                Thread.sleep(MUTEX_RETRY_SLEEP_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        // Fallback once if contention persists
        return dbFallback.apply(id);
    }

    public void evict(String key) {
        stringRedisTemplate.delete(key);
    }

    private void unlock(String lockKey, String token) {
        try {
            stringRedisTemplate.execute(unlockScript, Collections.singletonList(lockKey), token);
        } catch (Exception e) {
            log.warn("Failed to unlock mutex key={}", lockKey, e);
        }
    }

    private <R> R deserialize(String json, Class<R> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Deserialize cache value failed for type=" + type.getSimpleName(), e);
        }
    }
}
