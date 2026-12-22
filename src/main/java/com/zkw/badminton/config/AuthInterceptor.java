package com.zkw.badminton.config;

import com.zkw.badminton.common.AuthContext;
import com.zkw.badminton.common.BizException;
import com.zkw.badminton.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.servlet.HandlerInterceptor;

@RequiredArgsConstructor
public class AuthInterceptor implements HandlerInterceptor {

    private final AuthService authService;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String header = request.getHeader("Authorization");
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw new BizException(401, "未登录，请先调用 POST /api/auth/login 获取 token");
        }
        Long userId = authService.resolve(header.substring(7).trim());
        if (userId == null) {
            throw new BizException(401, "登录已失效或 token 无效，请重新登录");
        }
        request.setAttribute(AuthContext.ATTR, userId);
        return true;
    }
}
