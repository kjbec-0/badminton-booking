package com.zkw.badminton;

import com.zkw.badminton.common.GlobalExceptionHandler;
import com.zkw.badminton.config.WebAuthConfig;
import com.zkw.badminton.controller.AuthController;
import com.zkw.badminton.controller.BookingController;
import com.zkw.badminton.controller.FeedController;
import com.zkw.badminton.dto.CancelBookingResponse;
import com.zkw.badminton.dto.GrabBookingResponse;
import com.zkw.badminton.service.AuthService;
import com.zkw.badminton.service.BookingService;
import com.zkw.badminton.service.FeedService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Spring MVC 上下文级测试：真实的拦截器 + 控制器 + 全局异常处理 + JSON 绑定，
 * 业务服务与 AuthService 用 Mock 替身，因此不依赖 MySQL / Redis。
 */
@WebMvcTest
@ContextConfiguration(classes = AuthWebTest.Cfg.class)
class AuthWebTest {

    @Configuration
    @Import({AuthController.class, BookingController.class, FeedController.class,
            GlobalExceptionHandler.class, WebAuthConfig.class})
    static class Cfg {
    }

    @Autowired MockMvc mvc;
    @MockitoBean AuthService authService;
    @MockitoBean BookingService bookingService;
    @MockitoBean FeedService feedService;

    @BeforeEach
    void tokens() {
        when(authService.resolve("tok-1001")).thenReturn(1001L);
        when(authService.resolve("nope")).thenReturn(null);  // Mockito 对 Long 默认返回 0，需显式声明「无效 token」
    }

    private static final String GRAB_BODY = "{\"userId\":1001,\"slotIds\":[1,2]}";

    @Test
    void loginReturnsToken() throws Exception {
        when(authService.login(1001L)).thenReturn("tok-1001");
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("{\"userId\":1001}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.token").value("tok-1001"));
    }

    @Test
    void grabWithoutTokenIs401() throws Exception {
        mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON).content(GRAB_BODY))
                .andExpect(status().isUnauthorized());
        verify(bookingService, never()).grab(any());
    }

    @Test
    void grabWithUnknownTokenIs401() throws Exception {
        mvc.perform(post("/api/bookings").header("Authorization", "Bearer nope")
                        .contentType(MediaType.APPLICATION_JSON).content(GRAB_BODY))
                .andExpect(status().isUnauthorized());
        verify(bookingService, never()).grab(any());
    }

    @Test
    void grabForAnotherUserIs403() throws Exception {
        mvc.perform(post("/api/bookings").header("Authorization", "Bearer tok-1001")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"userId\":2002,\"slotIds\":[1]}"))
                .andExpect(status().isForbidden());
        verify(bookingService, never()).grab(any());
    }

    @Test
    void grabAsSelfIsAccepted() throws Exception {
        when(bookingService.grab(any())).thenReturn(new GrabBookingResponse(1L, "QUEUED", List.of(1L, 2L)));
        mvc.perform(post("/api/bookings").header("Authorization", "Bearer tok-1001")
                        .contentType(MediaType.APPLICATION_JSON).content(GRAB_BODY))
                .andExpect(status().isAccepted());
        verify(bookingService).grab(any());
    }

    @Test
    void cancelUsesLoggedInUserWhenParamOmitted() throws Exception {
        when(bookingService.cancel(7L, 1001L)).thenReturn(new CancelBookingResponse(7L, "CANCELED", List.of(1L), 1));
        mvc.perform(delete("/api/bookings/7").header("Authorization", "Bearer tok-1001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELED"));
        verify(bookingService).cancel(7L, 1001L);
    }

    @Test
    void cancelWithOtherUserIdParamIs403() throws Exception {
        mvc.perform(delete("/api/bookings/7?userId=2002").header("Authorization", "Bearer tok-1001"))
                .andExpect(status().isForbidden());
        verify(bookingService, never()).cancel(anyLong(), anyLong());
    }

    @Test
    void cancelWithoutTokenIs401() throws Exception {
        mvc.perform(delete("/api/bookings/7?userId=1001")).andExpect(status().isUnauthorized());
        verify(bookingService, never()).cancel(anyLong(), anyLong());
    }

    @Test
    void listingAnotherUsersOrdersIs403() throws Exception {
        mvc.perform(get("/api/bookings/user/2002").header("Authorization", "Bearer tok-1001"))
                .andExpect(status().isForbidden());
    }

    @Test
    void orderDetailWithoutTokenIs401() throws Exception {
        mvc.perform(get("/api/bookings/7")).andExpect(status().isUnauthorized());
        verify(bookingService, never()).getOrderDetail(anyLong(), any());
    }

    @Test
    void orderDetailPassesLoggedInUserId() throws Exception {
        when(bookingService.getOrderDetail(7L, 1001L)).thenReturn(java.util.Map.of("order", java.util.Map.of("id", 7L)));
        mvc.perform(get("/api/bookings/7").header("Authorization", "Bearer tok-1001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.order.id").value(7));
        verify(bookingService).getOrderDetail(7L, 1001L);
    }

    @Test
    void orderDetailForAnotherUserIs403() throws Exception {
        when(bookingService.getOrderDetail(7L, 1001L))
                .thenThrow(new com.zkw.badminton.common.BizException(403, "无权查看他人订单"));
        mvc.perform(get("/api/bookings/7").header("Authorization", "Bearer tok-1001"))
                .andExpect(status().isForbidden());
    }

    @Test
    void publishFeedAsAnotherUserIs403() throws Exception {
        mvc.perform(post("/api/feeds").header("Authorization", "Bearer tok-1001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":2002,\"venueId\":1,\"title\":\"t\",\"content\":\"c\"}"))
                .andExpect(status().isForbidden());
        verify(feedService, never()).publish(any());
    }

    @Test
    void feedScrollStaysPublic() throws Exception {
        mvc.perform(get("/api/feeds/scroll")).andExpect(status().isOk());
    }
}
