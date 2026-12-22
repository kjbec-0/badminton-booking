package com.zkw.badminton.config;

import com.zkw.badminton.service.AuthService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** 仅保护预约与发动态；场馆查询、动态滚动查询、管理/对账接口保持开放（演示环境）。 */
@Configuration
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "booking.auth", name = "enabled", havingValue = "true", matchIfMissing = true)
public class WebAuthConfig implements WebMvcConfigurer {

    private final AuthService authService;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new AuthInterceptor(authService))
                .addPathPatterns("/api/bookings", "/api/bookings/**", "/api/feeds");
    }
}
