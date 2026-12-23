package com.zkw.badminton.controller;

import com.zkw.badminton.common.ApiResponse;
import com.zkw.badminton.dto.CancelBookingResponse;
import com.zkw.badminton.dto.GrabBookingRequest;
import com.zkw.badminton.dto.GrabBookingResponse;
import com.zkw.badminton.entity.BookingOrder;
import com.zkw.badminton.service.BookingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@Tag(name = "高并发抢场预约")
@RestController
@RequestMapping("/api/bookings")
@RequiredArgsConstructor
public class BookingController {

    private final BookingService bookingService;

    @Operation(summary = "原子抢场（支持 1 小时或连续 2 小时，单次 Lua + Redis Stream 异步落库）")
    @PostMapping
    public ResponseEntity<ApiResponse<GrabBookingResponse>> grab(@Valid @RequestBody GrabBookingRequest req,
                                                                       jakarta.servlet.http.HttpServletRequest http) {
        com.zkw.badminton.common.AuthContext.requireSame(http, req.getUserId());
        GrabBookingResponse resp = bookingService.grab(req);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok("已受理，异步落库中", resp));
    }

    @Operation(summary = "原子取消预约并归还库存（分布式锁 + 事务 + Lua，防双退；启用登录态时 userId 可省略，若提供需与登录用户一致）")
    @DeleteMapping("/{orderId}")
    public ApiResponse<CancelBookingResponse> cancel(@PathVariable Long orderId,
                                                  @RequestParam(required = false) Long userId,
                                                  jakarta.servlet.http.HttpServletRequest http) {
        userId = com.zkw.badminton.common.AuthContext.resolve(http, userId);
        return ApiResponse.ok("已取消并归还库存", bookingService.cancel(orderId, userId));
    }

    @Operation(summary = "查询订单及明细（校验订单归属，仅允许查看本人订单）")
    @GetMapping("/{orderId}")
    public ApiResponse<Map<String, Object>> detail(@PathVariable Long orderId,
                                                   jakarta.servlet.http.HttpServletRequest http) {
        return ApiResponse.ok(bookingService.getOrderDetail(orderId, com.zkw.badminton.common.AuthContext.current(http)));
    }

    @Operation(summary = "查询某用户的订单列表")
    @GetMapping("/user/{userId}")
    public ApiResponse<List<BookingOrder>> userOrders(@PathVariable Long userId,
                                                  jakarta.servlet.http.HttpServletRequest http) {
        com.zkw.badminton.common.AuthContext.requireSame(http, userId);
        return ApiResponse.ok(bookingService.listUserOrders(userId));
    }
}
