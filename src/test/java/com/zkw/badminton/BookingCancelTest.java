package com.zkw.badminton;

import com.zkw.badminton.common.BizException;
import com.zkw.badminton.config.BookingProperties;
import com.zkw.badminton.dto.CancelBookingResponse;
import com.zkw.badminton.entity.BookingOrder;
import com.zkw.badminton.entity.BookingOrderItem;
import com.zkw.badminton.mapper.BookingOrderItemMapper;
import com.zkw.badminton.mapper.BookingOrderMapper;
import com.zkw.badminton.mapper.CourtSlotMapper;
import com.zkw.badminton.service.BookingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BookingCancelTest {

    private static final long USER_ID = 1001L;
    private static final long ORDER_ID = 9_000_000_000_000_002L;
    private static final String LOCK_KEY = "lock:order:user:1001";

    @Mock CourtSlotMapper slotMapper;
    @Mock BookingOrderMapper orderMapper;
    @Mock BookingOrderItemMapper itemMapper;
    @Mock StringRedisTemplate redis;
    @Mock ValueOperations<String, String> valueOps;
    @Mock DefaultRedisScript<Long> grabScript;
    @Mock DefaultRedisScript<Long> cancelScript;
    @Mock DefaultRedisScript<Long> unlockScript;
    @Mock TransactionTemplate tx;

    private final List<String> events = new ArrayList<>();
    private BookingService service;
    private java.time.Clock clock = java.time.Clock.fixed(
            java.time.LocalDateTime.of(2026, 12, 22, 10, 30).atZone(java.time.ZoneId.systemDefault()).toInstant(),
            java.time.ZoneId.systemDefault());

    private com.zkw.badminton.entity.CourtSlot slot(long id, int startHour) {
        com.zkw.badminton.entity.CourtSlot s = new com.zkw.badminton.entity.CourtSlot();
        s.setId(id);
        s.setSlotDate(java.time.LocalDate.of(2026, 12, 22));
        s.setStartHour(startHour);
        return s;
    }

    @BeforeEach
    void setUp() {
        service = new BookingService(slotMapper, orderMapper, itemMapper, redis,
                grabScript, cancelScript, unlockScript, tx, new BookingProperties(), clock);
    }

    private void stubLock(boolean acquired) {
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent(eq(LOCK_KEY), anyString(), any(Duration.class))).thenAnswer(inv -> {
            events.add("lock");
            return acquired;
        });
    }

    private void stubUnlock() {
        when(redis.execute(eq(unlockScript), eq(List.of(LOCK_KEY)), anyString())).thenAnswer(inv -> {
            events.add("unlock");
            return 1L;
        });
    }

    @SuppressWarnings("unchecked")
    private void stubTx() {
        when(tx.execute(any())).thenAnswer(inv -> {
            events.add("tx-begin");
            // 回调抛异常即等价于 TransactionTemplate 回滚并向上抛出
            Object r = ((TransactionCallback<Object>) inv.getArgument(0)).doInTransaction(new SimpleTransactionStatus());
            events.add("tx-commit");
            return r;
        });
    }

    private BookingOrder order(long userId, int status) {
        BookingOrder o = new BookingOrder();
        o.setId(ORDER_ID);
        o.setUserId(userId);
        o.setStatus(status);
        return o;
    }

    private BookingOrderItem item(long slotId) {
        BookingOrderItem i = new BookingOrderItem();
        i.setOrderId(ORDER_ID);
        i.setUserId(USER_ID);
        i.setSlotId(slotId);
        i.setStatus(1);
        return i;
    }

    @Test
    void cancelRestoresDbThenRedisInsideLockAndReleasesLockLast() {
        stubLock(true);
        stubUnlock();
        stubTx();
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(USER_ID, 1));
        when(orderMapper.markCanceled(ORDER_ID)).thenReturn(1);
        when(itemMapper.selectList(any())).thenReturn(List.of(item(2L), item(1L)));  // 故意乱序
        when(slotMapper.restoreStock(anyLong())).thenReturn(1);
        when(redis.execute(eq(cancelScript), anyList(), any(), any())).thenAnswer(inv -> {
            events.add("lua-cancel");
            return 2L;
        });

        CancelBookingResponse resp = service.cancel(ORDER_ID, USER_ID);

        assertEquals("CANCELED", resp.getStatus());
        assertEquals(List.of(1L, 2L), resp.getSlotIds());
        assertEquals(2, resp.getRedisReleasedSlots());
        assertEquals(List.of("lock", "tx-begin", "tx-commit", "lua-cancel", "unlock"), events,
                "DB 事务提交后才执行 Redis 归还，最后才释放分布式锁");

        InOrder inOrder = inOrder(orderMapper, itemMapper, slotMapper);
        inOrder.verify(orderMapper).markCanceled(ORDER_ID);
        inOrder.verify(itemMapper).markCanceledByOrderId(ORDER_ID);
        inOrder.verify(slotMapper).restoreStock(1L);
        inOrder.verify(slotMapper).restoreStock(2L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> keys = ArgumentCaptor.forClass(List.class);
        verify(redis).execute(eq(cancelScript), keys.capture(), eq("2"), eq("1001"));
        assertEquals(List.of("slot:stock:1", "slot:stock:2", "slot:booked:1", "slot:booked:2"), keys.getValue());
        verify(itemMapper, org.mockito.Mockito.times(1)).selectList(any());
    }

    @Test
    void secondCancelOfSameOrderIsRejectedAndNeverRestoresStockTwice() {
        stubLock(true);
        stubUnlock();
        stubTx();
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(USER_ID, 2));
        when(orderMapper.markCanceled(ORDER_ID)).thenReturn(0);   // 条件更新未命中 => 已取消

        BizException ex = assertThrows(BizException.class, () -> service.cancel(ORDER_ID, USER_ID));

        assertEquals(409, ex.getCode());
        verify(slotMapper, never()).restoreStock(anyLong());
        verify(redis, never()).execute(eq(cancelScript), anyList(), any(), any());
        assertEquals(List.of("lock", "tx-begin", "unlock"), events, "异常回滚路径同样必须释放锁");
    }

    @Test
    void cancelingSomeoneElsesOrderIsForbidden() {
        stubLock(true);
        stubUnlock();
        stubTx();
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(2002L, 1));

        BizException ex = assertThrows(BizException.class, () -> service.cancel(ORDER_ID, USER_ID));

        assertEquals(403, ex.getCode());
        verify(orderMapper, never()).markCanceled(anyLong());
        verify(slotMapper, never()).restoreStock(anyLong());
    }

    @Test
    void orderStillInStreamReturns404() {
        stubLock(true);
        stubUnlock();
        stubTx();
        when(orderMapper.selectById(ORDER_ID)).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> service.cancel(ORDER_ID, USER_ID));

        assertEquals(404, ex.getCode());
        verify(redis, never()).execute(eq(cancelScript), anyList(), any(), any());
    }

    @Test
    void dbRestoreRefusedRollsBackAndSkipsRedis() {
        stubLock(true);
        stubUnlock();
        stubTx();
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(USER_ID, 1));
        when(orderMapper.markCanceled(ORDER_ID)).thenReturn(1);
        when(itemMapper.selectList(any())).thenReturn(List.of(item(1L)));
        when(slotMapper.restoreStock(1L)).thenReturn(0);   // DB 库存已满 => 数据不一致，拒绝制造脏库存

        assertThrows(IllegalStateException.class, () -> service.cancel(ORDER_ID, USER_ID));

        verify(redis, never()).execute(eq(cancelScript), anyList(), any(), any());
        assertEquals("unlock", events.get(events.size() - 1));
    }

    @Test
    void redisFailureAfterCommitDoesNotFailTheCancel() {
        stubLock(true);
        stubUnlock();
        stubTx();
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(USER_ID, 1));
        when(orderMapper.markCanceled(ORDER_ID)).thenReturn(1);
        when(itemMapper.selectList(any())).thenReturn(List.of(item(1L)));
        when(slotMapper.restoreStock(1L)).thenReturn(1);
        when(redis.execute(eq(cancelScript), anyList(), any(), any())).thenThrow(new IllegalStateException("redis down"));

        CancelBookingResponse resp = service.cancel(ORDER_ID, USER_ID);

        assertEquals(0, resp.getRedisReleasedSlots(), "Redis 少归还只会少卖不会超卖，交由对账发现");
        assertEquals("unlock", events.get(events.size() - 1));
    }

    @Test
    void startedSlotCannotBeCanceled() {
        stubLock(true);
        stubUnlock();
        stubTx();
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(USER_ID, 1));
        when(itemMapper.selectList(any())).thenReturn(List.of(item(1L), item(2L)));
        when(slotMapper.selectBatchIds(any())).thenReturn(List.of(slot(1L, 10), slot(2L, 11)));  // 10:00 已开始

        BizException ex = assertThrows(BizException.class, () -> service.cancel(ORDER_ID, USER_ID));

        assertEquals(409, ex.getCode());
        verify(orderMapper, never()).markCanceled(anyLong());
        verify(slotMapper, never()).restoreStock(anyLong());
        verify(redis, never()).execute(eq(cancelScript), anyList(), any(), any());
        assertEquals("unlock", events.get(events.size() - 1));
    }

    @Test
    void futureSlotCanStillBeCanceled() {
        stubLock(true);
        stubUnlock();
        stubTx();
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(USER_ID, 1));
        when(orderMapper.markCanceled(ORDER_ID)).thenReturn(1);
        when(itemMapper.selectList(any())).thenReturn(List.of(item(1L)));
        when(slotMapper.selectBatchIds(any())).thenReturn(List.of(slot(1L, 11)));  // 11:00 未开始
        when(slotMapper.restoreStock(1L)).thenReturn(1);
        when(redis.execute(eq(cancelScript), anyList(), any(), any())).thenReturn(1L);

        assertEquals("CANCELED", service.cancel(ORDER_ID, USER_ID).getStatus());
    }

    @Test
    void lockContentionReturns409WithoutOpeningTransaction() {
        stubLock(false);

        BizException ex = assertThrows(BizException.class, () -> service.cancel(ORDER_ID, USER_ID));

        assertEquals(409, ex.getCode());
        verify(tx, never()).execute(any());
        verify(redis, never()).execute(eq(unlockScript), anyList(), any());
    }

    @Test
    void orderDetailRejectsOtherUserBeforeLoadingItems() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(2002L, 1));

        BizException ex = assertThrows(BizException.class, () -> service.getOrderDetail(ORDER_ID, USER_ID));

        assertEquals(403, ex.getCode());
        verify(itemMapper, never()).selectList(any());
    }

    @Test
    void orderDetailAllowsOwnerAndNullWhenAuthDisabled() {
        when(orderMapper.selectById(ORDER_ID)).thenReturn(order(USER_ID, 1));
        when(itemMapper.selectList(any())).thenReturn(List.of(item(1L)));

        var owned = service.getOrderDetail(ORDER_ID, USER_ID);
        assertEquals(ORDER_ID, ((BookingOrder) owned.get("order")).getId());
        assertEquals(1, ((List<?>) owned.get("items")).size());

        var noAuth = service.getOrderDetail(ORDER_ID, null);
        assertEquals(ORDER_ID, ((BookingOrder) noAuth.get("order")).getId());
    }
}
