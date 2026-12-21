package com.zkw.badminton.controller;

import com.zkw.badminton.common.ApiResponse;
import com.zkw.badminton.common.BizException;
import com.zkw.badminton.dto.NearbyVenueDTO;
import com.zkw.badminton.entity.CourtSlot;
import com.zkw.badminton.entity.Venue;
import com.zkw.badminton.service.SlotService;
import com.zkw.badminton.service.VenueService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

@Tag(name = "场馆与时段")
@RestController
@RequestMapping("/api/venues")
@RequiredArgsConstructor
public class VenueController {

    private final VenueService venueService;
    private final SlotService slotService;

    @Operation(summary = "查询场馆详情（互斥锁重建防击穿 + 空值占位防穿透）")
    @GetMapping("/{id}")
    public ApiResponse<Venue> getById(@PathVariable Long id) {
        Venue venue = venueService.getById(id);
        if (venue == null) {
            throw new BizException(404, "场馆不存在");
        }
        return ApiResponse.ok(venue);
    }

    @Operation(summary = "查询场馆详情（仅空值占位防穿透）")
    @GetMapping("/{id}/pass-through")
    public ApiResponse<Venue> getByIdPassThrough(@PathVariable Long id) {
        Venue venue = venueService.getByIdPassThrough(id);
        if (venue == null) {
            throw new BizException(404, "场馆不存在");
        }
        return ApiResponse.ok(venue);
    }

    @Operation(summary = "附近场馆检索（基于 Redis GEO 距离升序排序）")
    @GetMapping("/nearby")
    public ApiResponse<List<NearbyVenueDTO>> nearby(
            @RequestParam double lng,
            @RequestParam double lat,
            @RequestParam(defaultValue = "20") double radiusKm,
            @RequestParam(defaultValue = "10") int limit) {
        return ApiResponse.ok(venueService.findNearby(lng, lat, radiusKm, limit));
    }

    @Operation(summary = "查询场馆某天各场地时段库存")
    @GetMapping("/{id}/slots")
    public ApiResponse<List<CourtSlot>> listSlots(
            @PathVariable Long id,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        LocalDate target = date == null ? LocalDate.now() : date;
        return ApiResponse.ok(slotService.listByVenueAndDate(id, target));
    }
}
