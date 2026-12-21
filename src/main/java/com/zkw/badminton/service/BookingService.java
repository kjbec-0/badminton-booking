package com.zkw.badminton.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.zkw.badminton.common.BizException;
import com.zkw.badminton.common.RedisKeys;
import com.zkw.badminton.common.SnowflakeIdGenerator;
import com.zkw.badminton.config.BookingProperties;
import com.zkw.badminton.dto.GrabBookingRequest;
import com.zkw.badminton.dto.GrabBookingResponse;
import com.zkw.badminton.entity.BookingOrder;
import com.zkw.badminton.entity.BookingOrderItem;
import com.zkw.badminton.entity.CourtSlot;
import com.zkw.badminton.mapper.BookingOrderItemMapper;
import com.zkw.badminton.mapper.BookingOrderMapper;
import com.zkw.badminton.mapper.CourtSlotMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class BookingService {

    private final CourtSlotMapper courtSlotMapper;
    private final BookingOrderMapper bookingOrderMapper;
    private final BookingOrderItemMapper bookingOrderItemMapper;
    private final StringRedisTemplate stringRedisTemplate;
    private final DefaultRedisScript<Long> bookingGrabScript;
    private final BookingProperties properties;

    /**
     * 高并发抢场入口：支持 1 小时或连续 2 小时原子预约。
     * 所有校验（重复预约 + 全时段库存）+ 原子扣减 + Redis Stream 投递合并为单次 Lua 调用。
     */
    public GrabBookingResponse grab(GrabBookingRequest req) {
        List<Long> uniqueIds = req.getSlotIds().stream().distinct().sorted().toList();
        if (uniqueIds.size() != req.getSlotIds().size()) {
            throw new BizException(400, "不能重复提交相同的时段 ID");
        }
        if (uniqueIds.size() > 2) {
            throw new BizException(400, "一次最多预约连续 2 个时段（2小时）");
        }

        List<CourtSlot> slots = courtSlotMapper.selectBatchIds(uniqueIds);
        if (slots.size() != uniqueIds.size()) {
            throw new BizException(404, "部分场地时段不存在");
        }
        slots.sort(Comparator.comparingInt(CourtSlot::getStartHour));

        CourtSlot first = slots.get(0);
        if (slots.size() == 2) {
            CourtSlot second = slots.get(1);
            boolean sameCourt = first.getVenueId().equals(second.getVenueId())
                    && first.getCourtNo().equals(second.getCourtNo())
                    && first.getSlotDate().equals(second.getSlotDate());
            boolean consecutive = second.getStartHour() == first.getStartHour() + 1;
            if (!sameCourt || !consecutive) {
                throw new BizException(400, "一次预约 2 小时时，必须为同一场馆、同一场地、同一天且连续的两个时段");
            }
        }

        List<Long> orderedSlotIds = slots.stream().map(CourtSlot::getId).toList();
        long orderId = SnowflakeIdGenerator.nextId();

        // 构造 Lua KEYS: [stockKeys..., bookedKeys..., streamKey]
        List<String> keys = new ArrayList<>(orderedSlotIds.size() * 2 + 1);
        for (Long slotId : orderedSlotIds) {
            keys.add(RedisKeys.slotStock(slotId));
        }
        for (Long slotId : orderedSlotIds) {
            keys.add(RedisKeys.slotBooked(slotId));
        }
        keys.add(properties.getStream().getKey());

        String slotIdsCsv = orderedSlotIds.stream().map(String::valueOf).collect(Collectors.joining(","));

        Long result = stringRedisTemplate.execute(
                bookingGrabScript,
                keys,
                String.valueOf(orderedSlotIds.size()),
                String.valueOf(orderId),
                String.valueOf(req.getUserId()),
                String.valueOf(first.getVenueId()),
                String.valueOf(first.getCourtNo()),
                first.getSlotDate().toString(),
                slotIdsCsv
        );

        if (result == null) {
            throw new BizException(500, "Lua 抢场脚本执行异常");
        }
        return switch (result.intValue()) {
            case 0 -> new GrabBookingResponse(orderId, "QUEUED", orderedSlotIds);
            case 1 -> throw new BizException(409, "所选时段库存不足，已整体放弃预约");
            case 2 -> throw new BizException(409, "请勿重复预约同一时段");
            default -> throw new BizException(500, "未知的抢场状态码: " + result);
        };
    }

    public Map<String, Object> getOrderDetail(Long orderId) {
        BookingOrder order = bookingOrderMapper.selectById(orderId);
        if (order == null) {
            throw new BizException(404, "订单不存在或仍在异步落库中");
        }
        List<BookingOrderItem> items = bookingOrderItemMapper.selectList(
                new LambdaQueryWrapper<BookingOrderItem>().eq(BookingOrderItem::getOrderId, orderId)
        );
        Map<String, Object> data = new HashMap<>();
        data.put("order", order);
        data.put("items", items);
        return data;
    }

    public List<BookingOrder> listUserOrders(Long userId) {
        return bookingOrderMapper.selectList(
                new LambdaQueryWrapper<BookingOrder>()
                        .eq(BookingOrder::getUserId, userId)
                        .orderByDesc(BookingOrder::getCreatedAt)
        );
    }
}
