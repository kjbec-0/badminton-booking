package com.zkw.badminton.service;

import com.zkw.badminton.common.RedisKeys;
import com.zkw.badminton.config.BookingProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.UUID;

/**
 * 演示级登录态：项目没有用户表/密码体系，登录仅按 userId 签发随机 token 存入 Redis（带 TTL），
 * 用于验证「请求身份 = 操作对象」，不等同于真正的身份认证。
 */
@Service
@RequiredArgsConstructor
public class AuthService {

    private final StringRedisTemplate redis;
    private final BookingProperties properties;

    public String login(Long userId) {
        String token = UUID.randomUUID().toString().replace("-", "");
        redis.opsForValue().set(RedisKeys.authToken(token), String.valueOf(userId),
                Duration.ofMinutes(properties.getAuth().getTokenTtlMinutes()));
        return token;
    }

    /** @return token 对应的 userId；无效或已过期返回 null */
    public Long resolve(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        String v = redis.opsForValue().get(RedisKeys.authToken(token));
        if (v == null) {
            return null;
        }
        try {
            return Long.valueOf(v);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public void logout(String token) {
        if (token != null && !token.isBlank()) {
            redis.delete(RedisKeys.authToken(token));
        }
    }
}
