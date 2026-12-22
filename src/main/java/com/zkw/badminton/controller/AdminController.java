package com.zkw.badminton.controller;

import com.zkw.badminton.common.ApiResponse;
import com.zkw.badminton.common.BizException;
import com.zkw.badminton.entity.CourtSlot;
import com.zkw.badminton.service.ReconcileService;
import com.zkw.badminton.service.SlotService;
import com.zkw.badminton.service.StreamOrderConsumer;
import com.zkw.badminton.service.VenueService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@Tag(name = "运维与对账")
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminController {

    private final SlotService slotService;
    private final VenueService venueService;
    private final ReconcileService reconcileService;
    private final StreamOrderConsumer streamOrderConsumer;
    private final com.zkw.badminton.service.DemoDataService demoDataService;

    @Operation(summary = "演示数据初始化：生成未来 N 天各场馆的标准时段并预热 Redis / GEO（可重复调用）")
    @PostMapping("/demo/init")
    public ApiResponse<Map<String, Object>> demoInit(@RequestParam(defaultValue = "7") int days,
                                                     @RequestParam(defaultValue = "4") int courts) {
        if (days < 1 || days > 14 || courts < 1 || courts > 8) {
            throw new BizException(400, "days 需在 1-14，courts 需在 1-8");
        }
        return ApiResponse.ok(demoDataService.init(days, courts));
    }

    @Operation(summary = "预热全部时段库存到 Redis")
    @PostMapping("/slots/preload")
    public ApiResponse<Map<String, Object>> preloadSlots() {
        int count = slotService.preloadAllSlotsToRedis();
        return ApiResponse.ok(Map.of("preloadedSlots", count));
    }

    @Operation(summary = "同步全部营业场馆经纬度到 Redis GEO")
    @PostMapping("/venues/geo-sync")
    public ApiResponse<Map<String, Object>> syncGeo() {
        int count = venueService.loadAllGeo();
        return ApiResponse.ok(Map.of("syncedVenues", count));
    }

    @Operation(summary = "压测重置指定时段库存、已购集合与测试明细")
    @PostMapping("/slots/{slotId}/reset")
    public ApiResponse<CourtSlot> resetSlot(@PathVariable Long slotId, @RequestParam(defaultValue = "100") int capacity) {
        if (capacity < 0) {
            throw new BizException(400, "capacity 不能为负数");
        }
        CourtSlot updated = slotService.resetSlotForTest(slotId, capacity);
        if (updated == null) {
            throw new BizException(404, "时段不存在");
        }
        return ApiResponse.ok(updated);
    }

    @Operation(summary = "库存与订单对账报表（校验 0 超卖、0 重复预约）")
    @GetMapping("/reconcile")
    public ApiResponse<Map<String, Object>> reconcile() {
        return ApiResponse.ok(reconcileService.reconcileAll());
    }

    @Operation(summary = "查看 Redis Stream 消费者组 Pending 积压情况")
    @GetMapping("/stream/pending")
    public ApiResponse<Map<String, Object>> pending() {
        return ApiResponse.ok(streamOrderConsumer.pendingSummary());
    }
}
