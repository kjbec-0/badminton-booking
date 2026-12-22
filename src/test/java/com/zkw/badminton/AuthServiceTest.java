package com.zkw.badminton;

import com.zkw.badminton.config.BookingProperties;
import com.zkw.badminton.service.AuthService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock StringRedisTemplate redis;
    @Mock ValueOperations<String, String> ops;
    private AuthService service;

    @BeforeEach
    void setUp() {
        lenient().when(redis.opsForValue()).thenReturn(ops);
        service = new AuthService(redis, new BookingProperties());
    }

    @Test
    void loginStoresUserIdUnderRandomTokenWithTtl() {
        String t1 = service.login(1001L);
        String t2 = service.login(1001L);

        assertNotEquals(t1, t2);
        verify(ops).set(org.mockito.ArgumentMatchers.eq("auth:token:" + t1),
                org.mockito.ArgumentMatchers.eq("1001"), org.mockito.ArgumentMatchers.eq(Duration.ofMinutes(120)));
    }

    @Test
    void resolveReturnsUserIdOrNull() {
        when(ops.get("auth:token:abc")).thenReturn("1001");
        when(ops.get("auth:token:gone")).thenReturn(null);
        when(ops.get("auth:token:bad")).thenReturn("not-a-number");

        assertEquals(1001L, service.resolve("abc"));
        assertNull(service.resolve("gone"));
        assertNull(service.resolve("bad"));
        assertNull(service.resolve(" "));
        assertNull(service.resolve(null));
    }

    @Test
    void logoutDeletesToken() {
        service.logout("abc");
        verify(redis).delete("auth:token:abc");
        service.logout(null);
        verifyNoInteractions(ops);
    }
}
