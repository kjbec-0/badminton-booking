package com.zkw.badminton.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.zkw.badminton.common.BizException;
import com.zkw.badminton.common.RedisKeys;
import com.zkw.badminton.common.SnowflakeIdGenerator;
import com.zkw.badminton.config.BookingProperties;
import com.zkw.badminton.dto.CancelBookingResponse;
import com.zkw.badminton.dto.GrabBookingRequest;
import com.zkw.badminton.dto.GrabBookingResponse;
import com.zkw.badminton.entity.BookingOrder;
import com.zkw.badminton.entity.BookingOrderItem;
import com.zkw.badminton.entity.CourtSlot;
import com.zkw.badminton.mapper.BookingOrderItemMapper;
import com.zkw.badminton.mapper.BookingOrderMapper;
import com.zkw.badminton.mapper.CourtSlotMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class BookingService {

    private static final Duration CANCEL_LOCK_TTL = Duration.ofSeconds(10);
    private static final int CANCEL_LOCK_MAX_ATTEMPTS = 5;
    private static final long CANCEL_LOCK_RETRY_MS = 100;

    private final CourtSlotMapper courtSlotMapper;
    private final BookingOrderMapper bookingOrderMapper;
    private final BookingOrderItemMapper bookingOrderItemMapper;
    private final StringRedisTemplate stringRedisTemplate;
    private final DefaultRedisScript<Long> bookingGrabScript;
    private final DefaultRedisScript<Long> bookingCancelScript;
    private final DefaultRedisScript<Long> unlockScript;
    private final TransactionTemplate transactionTemplate;
    private final BookingProperties properties;
    private final java.time.Clock clock;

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

    /**
     * 原子取消预约并归还库存。
     *
     * 调用顺序（与 OrderPersistenceService 复用同一把用户级分布式锁，互斥落库与取消）：
     *   加锁 -> TransactionTemplate{校验归属/状态 -> 订单条件置为已取消 -> 明细置为已取消 -> DB 库存归还} 提交
     *        -> booking_cancel.lua(SREM 已购标记 + INCR Redis 库存) -> finally Lua 安全解锁
     *
     * 设计要点：
     * 1. 锁在事务提交之后才释放，避免「锁先释放、事务未提交」导致的并发双退。
     * 2. DB 先于 Redis：DB 失败整体回滚，Redis 完全未动；Redis 步骤失败只会让 Redis 库存偏小（少卖，不超卖），
     *    由对账接口发现并可通过预热修复。
     * 3. 双保险防双退：订单 status=1 的条件 UPDATE（影响行数为 0 即已取消）+ Lua 中 SREM 返回 1 才 INCR。
     */
    public CancelBookingResponse cancel(Long orderId, Long userId) {
        String lockKey = RedisKeys.orderLock(userId);
        String token = UUID.randomUUID().toString();
        if (!tryLock(lockKey, token)) {
            throw new BizException(409, "系统繁忙，该用户有订单正在处理，请稍后重试");
        }
        try {
            List<Long> slotIds = transactionTemplate.execute(status -> cancelInTransaction(orderId, userId));
            if (slotIds == null) {
                throw new BizException(500, "取消事务未返回结果");
            }
            int released = releaseRedisStock(slotIds, userId);
            return new CancelBookingResponse(orderId, "CANCELED", slotIds, released);
        } finally {
            // 事务已提交或回滚完毕，才可安全释放锁
            stringRedisTemplate.execute(unlockScript, Collections.singletonList(lockKey), token);
        }
    }

    private boolean tryLock(String lockKey, String token) {
        for (int i = 0; i < CANCEL_LOCK_MAX_ATTEMPTS; i++) {
            Boolean locked = stringRedisTemplate.opsForValue().setIfAbsent(lockKey, token, CANCEL_LOCK_TTL);
            if (Boolean.TRUE.equals(locked)) {
                return true;
            }
            try {
                Thread.sleep(CANCEL_LOCK_RETRY_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    private List<Long> cancelInTransaction(Long orderId, Long userId) {
        BookingOrder order = bookingOrderMapper.selectById(orderId);
        if (order == null) {
            throw new BizException(404, "订单不存在或仍在异步落库中，请稍后重试");
        }
        if (!order.getUserId().equals(userId)) {
            throw new BizException(403, "无权取消他人订单");
        }
        // 已开始（开始时间 <= 当前时间）的时段不可取消，避免场地被占用后再退
        List<Long> activeSlotIds = bookingOrderItemMapper.selectList(
                        new LambdaQueryWrapper<BookingOrderItem>()
                                .eq(BookingOrderItem::getOrderId, orderId)
                                .eq(BookingOrderItem::getStatus, 1))
                .stream().map(BookingOrderItem::getSlotId).toList();
        if (!activeSlotIds.isEmpty()) {
            java.time.LocalDateTime now = java.time.LocalDateTime.now(clock);
            for (CourtSlot s : courtSlotMapper.selectBatchIds(activeSlotIds)) {
                if (!s.getSlotDate().atTime(s.getStartHour(), 0).isAfter(now)) {
                    throw new BizException(409, "订单包含已开始的时段，不可取消");
                }
            }
        }
        if (bookingOrderMapper.markCanceled(orderId) == 0) {
            throw new BizException(409, "订单已取消，请勿重复操作");
        }

        List<Long> slotIds = bookingOrderItemMapper.selectList(
                        new LambdaQueryWrapper<BookingOrderItem>()
                                .eq(BookingOrderItem::getOrderId, orderId)
                                .eq(BookingOrderItem::getStatus, 1))
                .stream().map(BookingOrderItem::getSlotId).sorted().toList();
        if (slotIds.isEmpty()) {
            throw new BizException(409, "订单无有效明细，无需取消");
        }

        bookingOrderItemMapper.markCanceledByOrderId(orderId);
        // 固定升序归还库存，与落库/抢场加锁顺序一致，避免死锁
        for (Long slotId : slotIds) {
            if (courtSlotMapper.restoreStock(slotId) == 0) {
                // 库存已满却还要归还，说明数据已不一致，整体回滚留待对账排查，绝不制造脏库存
                throw new IllegalStateException("restoreStock refused, DB stock already full: slotId=" + slotId);
            }
        }
        return slotIds;
    }

    private int releaseRedisStock(List<Long> slotIds, Long userId) {
        List<String> keys = new ArrayList<>(slotIds.size() * 2);
        for (Long slotId : slotIds) {
            keys.add(RedisKeys.slotStock(slotId));
        }
        for (Long slotId : slotIds) {
            keys.add(RedisKeys.slotBooked(slotId));
        }
        try {
            Long released = stringRedisTemplate.execute(
                    bookingCancelScript, keys, String.valueOf(slotIds.size()), String.valueOf(userId));
            int count = released == null ? 0 : released.intValue();
            if (count != slotIds.size()) {
                log.warn("Redis release mismatch: userId={}, slotIds={}, released={}, run /api/admin/reconcile",
                        userId, slotIds, count);
            }
            return count;
        } catch (Exception e) {
            // DB 已提交，Redis 少归还只会少卖不会超卖；记录错误，交由对账发现
            log.error("Redis stock release failed after DB commit: userId={}, slotIds={}", userId, slotIds, e);
            return 0;
        }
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
