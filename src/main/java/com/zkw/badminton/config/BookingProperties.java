package com.zkw.badminton.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.script.DefaultRedisScript;

@Data
@Configuration
@ConfigurationProperties(prefix = "booking")
public class BookingProperties {
    private StreamConfig stream = new StreamConfig();
    private CacheConfig cache = new CacheConfig();
    private AuthConfig auth = new AuthConfig();

    @Data
    public static class AuthConfig {
        private boolean enabled = true;
        private long tokenTtlMinutes = 120;
    }

    @Data
    public static class StreamConfig {
        private boolean enabled = true;
        private String key = "stream:booking:orders";
        private String group = "g_booking_order";
        private String consumer = "c1";
        private int batchSize = 16;
        private long blockMs = 1000;
        private long pendingRetryMs = 3000;
        private long maxDelivery = 5;
    }

    @Data
    public static class CacheConfig {
        private long nullTtlMinutes = 2;
        private long venueTtlMinutes = 30;
        private long mutexTtlSeconds = 10;
    }

    @Bean
    public java.time.Clock clock() {
        return java.time.Clock.systemDefaultZone();
    }

    @Bean
    public DefaultRedisScript<Long> bookingGrabScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("lua/booking_grab.lua"));
        script.setResultType(Long.class);
        return script;
    }

    @Bean
    public DefaultRedisScript<Long> bookingCancelScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("lua/booking_cancel.lua"));
        script.setResultType(Long.class);
        return script;
    }

    @Bean
    public DefaultRedisScript<Long> unlockScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("lua/unlock.lua"));
        script.setResultType(Long.class);
        return script;
    }
}
