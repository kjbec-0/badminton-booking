package com.zkw.badminton.controller;

import com.zkw.badminton.common.ApiResponse;
import com.zkw.badminton.dto.CreateFeedRequest;
import com.zkw.badminton.dto.ScrollResultDTO;
import com.zkw.badminton.entity.FeedPost;
import com.zkw.badminton.service.FeedService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "约球动态（ZSet 滚动分页）")
@RestController
@RequestMapping("/api/feeds")
@RequiredArgsConstructor
public class FeedController {

    private final FeedService feedService;

    @Operation(summary = "发布约球动态（同步推送粉丝 ZSet 收件箱）")
    @PostMapping
    public ApiResponse<FeedPost> publish(@Valid @RequestBody CreateFeedRequest req,
                                       jakarta.servlet.http.HttpServletRequest http) {
        com.zkw.badminton.common.AuthContext.requireSame(http, req.getUserId());
        return ApiResponse.ok(feedService.publish(req));
    }

    @Operation(summary = "ZSet 游标滚动分页查询（不传 userId 查全局动态）")
    @GetMapping("/scroll")
    public ApiResponse<ScrollResultDTO<FeedPost>> scroll(
            @RequestParam(required = false) Long userId,
            @RequestParam(required = false) Long maxTime,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(defaultValue = "10") int count) {
        int safeCount = Math.min(Math.max(count, 1), 50);
        return ApiResponse.ok(feedService.scrollInbox(userId, maxTime, Math.max(offset, 0), safeCount));
    }
}
