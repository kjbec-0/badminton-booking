package com.zkw.badminton.controller;

import com.zkw.badminton.common.ApiResponse;
import com.zkw.badminton.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@Tag(name = "登录态（演示级 token）")
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @Data
    public static class LoginRequest {
        @NotNull(message = "userId 不能为空")
        private Long userId;
    }

    @Operation(summary = "演示登录：按 userId 签发 token（无密码体系），后续请求带 Authorization: Bearer <token>")
    @PostMapping("/login")
    public ApiResponse<Map<String, Object>> login(@Valid @RequestBody LoginRequest req) {
        String token = authService.login(req.getUserId());
        return ApiResponse.ok(Map.of("token", token, "userId", req.getUserId()));
    }

    @Operation(summary = "退出登录，token 立即失效")
    @PostMapping("/logout")
    public ApiResponse<Void> logout(@RequestHeader(value = "Authorization", required = false) String header) {
        if (header != null && header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            authService.logout(header.substring(7).trim());
        }
        return ApiResponse.ok(null);
    }
}
