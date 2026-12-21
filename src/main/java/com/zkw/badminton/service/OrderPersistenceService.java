package com.zkw.badminton.service;

import com.zkw.badminton.common.RedisKeys;
import com.zkw.badminton.entity.BookingOrder;
import com.zkw.badminton.entity.BookingOrderItem;
import com.zkw.badminton.entity.CourtSlot;
import com.zkw.badminton.mapper.BookingOrderItemMapper;
import com.zkw.badminton.mapper.BookingOrderMapper;
import com.zkw.badminton.mapper.CourtSlotMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * 订单落库服务（由 Redis Stream 消费者调用）：
 *
 * 重点修复了经典的「锁释放早于事务提交导致的重复预约」问题：
 * - 错误做法：在 @Transactional 方法内部 try/finally 获取并释放锁 → finally 释放锁后 Spring AOP 才提交事务，
 *            第二个线程立刻抢到锁并读取到未提交快照，穿透防重校验导致重复下单。
 * - 正确做法：分布式锁包裹编程式事务（TransactionTemplate），确保 DB 事务完全提交后，finally 才执行 Lua 解锁；
 *            并配合 tb_booking_order_item(user_id, slot_id) 唯一索引作为最终幂等兜底。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrderPersistenceService {

    private static final Duration LOCK_TTL = Duration.ofSeconds(10);

    private final StringRedisTemplate stringRedisTemplate;
    private final DefaultRedisScript<Long> unlockScript;
    private final TransactionTemplate transactionTemplate;
    private final CourtSlotMapper courtSlotMapper;
    private final BookingOrderMapper bookingOrderMapper;
    private final BookingOrderItemMapper bookingOrderItemMapper;

    /**
     * @return true 表示处理成功（可 XACK），false 表示锁争用需稍后重试（不 XACK，留待 XPENDING 重放）
     */
    public boolean persistOrder(
            Long orderId,
            Long userId,
            Long venueId,
            Integer courtNo,
            LocalDate slotDate,
            List<Long> slotIds) {

        String lockKey = RedisKeys.orderLock(userId);
        String token = UUID.randomUUID().toString();
        Boolean locked = stringRedisTemplate.opsForValue().setIfAbsent(lockKey, token, LOCK_TTL);
        if (!Boolean.TRUE.equals(locked)) {
            log.debug("Order lock busy for userId={}, orderId={}, will retry via XPENDING", userId, orderId);
            return false;
        }

        try {
            // 事务在锁内部执行完毕并提交后，才会进入 finally 释放分布式锁
            Boolean committed = transactionTemplate.execute(status -> {
                // 幂等检查：Stream 至少一次投递下，已落库的 orderId 直接确认
                if (bookingOrderMapper.selectById(orderId) != null) {
                    log.info("Order already persisted (idempotent skip): orderId={}", orderId);
                    return true;
                }

                // 固定顺序加行锁/扣库存，避免交叉顺序引发死锁
                List<Long> sortedSlotIds = slotIds.stream().sorted(Comparator.naturalOrder()).toList();
                List<CourtSlot> slots = courtSlotMapper.selectBatchIds(sortedSlotIds);
                if (slots.size() != sortedSlotIds.size()) {
                    throw new IllegalStateException("Slot not found for orderId=" + orderId);
                }

                // 业务层防重校验（在事务内且受外层分布式锁保护）
                for (Long slotId : sortedSlotIds) {
                    if (bookingOrderItemMapper.countActiveByUserAndSlot(userId, slotId) > 0) {
                        log.warn("Duplicate booking detected in DB check, skip orderId={}, userId={}, slotId={}",
                                orderId, userId, slotId);
                        return true;
                    }
                }

                BigDecimal totalAmount = BigDecimal.ZERO;
                for (CourtSlot slot : slots) {
                    int updated = courtSlotMapper.deductStockIfAvailable(slot.getId());
                    if (updated == 0) {
                        // 整个事务回滚，避免只扣了一个时段
                        status.setRollbackOnly();
                        log.warn("DB stock insufficient, rollback orderId={}, slotId={}", orderId, slot.getId());
                        return true;
                    }
                    totalAmount = totalAmount.add(slot.getPrice());
                }

                BookingOrder order = new BookingOrder();
                order.setId(orderId);
                order.setUserId(userId);
                order.setVenueId(venueId);
                order.setCourtNo(courtNo);
                order.setSlotDate(slotDate);
                order.setSlotCount(slots.size());
                order.setTotalAmount(totalAmount);
                order.setStatus(1);
                bookingOrderMapper.insert(order);

                for (CourtSlot slot : slots) {
                    BookingOrderItem item = new BookingOrderItem();
                    item.setOrderId(orderId);
                    item.setUserId(userId);
                    item.setSlotId(slot.getId());
                    item.setVenueId(venueId);
                    item.setCourtNo(courtNo);
                    item.setSlotDate(slotDate);
                    item.setStartHour(slot.getStartHour());
                    item.setPrice(slot.getPrice());
                    item.setStatus(1);
                    bookingOrderItemMapper.insert(item);
                }
                return true;
            });
            return Boolean.TRUE.equals(committed);
        } catch (DuplicateKeyException e) {
            // 唯一索引 uk_user_slot_active 兜底防重
            log.warn("Unique key duplicate guard triggered: orderId={}, userId={}", orderId, userId);
            return true;
        } finally {
            // 此时 TransactionTemplate 已提交或回滚，安全释放锁
            stringRedisTemplate.execute(unlockScript, Collections.singletonList(lockKey), token);
        }
    }
}
