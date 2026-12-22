package com.zkw.badminton;

import com.zkw.badminton.entity.BookingOrder;
import com.zkw.badminton.entity.BookingOrderItem;
import com.zkw.badminton.entity.CourtSlot;
import com.zkw.badminton.mapper.BookingOrderItemMapper;
import com.zkw.badminton.mapper.BookingOrderMapper;
import com.zkw.badminton.mapper.CourtSlotMapper;
import com.zkw.badminton.service.OrderPersistenceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证「分布式锁包裹编程式事务」的执行顺序（锁 -> 事务提交 -> 解锁）以及落库幂等、防重与回滚语义。
 */
@ExtendWith(MockitoExtension.class)
class OrderPersistenceServiceTest {

    private static final long USER_ID = 1001L;
    private static final long ORDER_ID = 9_000_000_000_000_001L;
    private static final String LOCK_KEY = "lock:order:user:1001";
    private static final LocalDate DATE = LocalDate.of(2026, 12, 22);

    @Mock StringRedisTemplate redis;
    @Mock ValueOperations<String, String> valueOps;
    @Mock DefaultRedisScript<Long> unlockScript;
    @Mock TransactionTemplate tx;
    @Mock CourtSlotMapper slotMapper;
    @Mock BookingOrderMapper orderMapper;
    @Mock BookingOrderItemMapper itemMapper;

    private final List<String> events = new ArrayList<>();
    private TransactionStatus lastTxStatus;
    private OrderPersistenceService service;

    @BeforeEach
    void setUp() {
        service = new OrderPersistenceService(redis, unlockScript, tx, slotMapper, orderMapper, itemMapper);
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
    private void stubTransactionRunsCallback() {
        when(tx.execute(any())).thenAnswer(inv -> {
            events.add("tx-begin");
            lastTxStatus = new SimpleTransactionStatus();
            Object result = ((TransactionCallback<Object>) inv.getArgument(0)).doInTransaction(lastTxStatus);
            events.add(lastTxStatus.isRollbackOnly() ? "tx-rollback" : "tx-commit");
            return result;
        });
    }

    private CourtSlot slot(long id, int hour, String price) {
        CourtSlot s = new CourtSlot();
        s.setId(id);
        s.setVenueId(1L);
        s.setCourtNo(1);
        s.setSlotDate(DATE);
        s.setStartHour(hour);
        s.setPrice(new BigDecimal(price));
        return s;
    }

    private void stubTwoSlots() {
        when(slotMapper.selectBatchIds(List.of(1L, 2L)))
                .thenReturn(new ArrayList<>(List.of(slot(1L, 18, "80.00"), slot(2L, 19, "90.00"))));
    }

    @Test
    void lockIsHeldUntilTransactionCommitsThenReleased() {
        stubLock(true);
        stubUnlock();
        stubTransactionRunsCallback();
        stubTwoSlots();
        when(slotMapper.deductStockIfAvailable(anyLong())).thenReturn(1);
        when(orderMapper.insert(any(BookingOrder.class))).thenAnswer(inv -> {
            events.add("insert-order");
            return 1;
        });

        // 故意乱序传入，验证内部按 slotId 升序处理
        boolean ack = service.persistOrder(ORDER_ID, USER_ID, 1L, 1, DATE, List.of(2L, 1L));

        assertTrue(ack);
        assertEquals(List.of("lock", "tx-begin", "insert-order", "tx-commit", "unlock"), events,
                "解锁必须发生在事务提交之后，否则会出现锁释放早于提交导致的重复预约");

        InOrder order = inOrder(slotMapper);
        order.verify(slotMapper).deductStockIfAvailable(1L);
        order.verify(slotMapper).deductStockIfAvailable(2L);

        ArgumentCaptor<BookingOrder> orderCaptor = ArgumentCaptor.forClass(BookingOrder.class);
        verify(orderMapper).insert(orderCaptor.capture());
        assertEquals(new BigDecimal("170.00"), orderCaptor.getValue().getTotalAmount());
        assertEquals(2, orderCaptor.getValue().getSlotCount());
        assertEquals(1, orderCaptor.getValue().getStatus());
        verify(itemMapper, times(2)).insert(any(BookingOrderItem.class));
    }

    @Test
    void lockBusyReturnsFalseWithoutTouchingDbOrUnlocking() {
        stubLock(false);

        boolean ack = service.persistOrder(ORDER_ID, USER_ID, 1L, 1, DATE, List.of(1L, 2L));

        assertFalse(ack, "拿不到锁时不应 XACK，消息留在 PEL 中等待重放");
        assertEquals(List.of("lock"), events);
        verify(tx, never()).execute(any());
        verify(redis, never()).execute(eq(unlockScript), any(List.class), any());
    }

    @Test
    void alreadyPersistedOrderIsIdempotentlyAcknowledged() {
        stubLock(true);
        stubUnlock();
        stubTransactionRunsCallback();
        when(orderMapper.selectById(ORDER_ID)).thenReturn(new BookingOrder());

        boolean ack = service.persistOrder(ORDER_ID, USER_ID, 1L, 1, DATE, List.of(1L, 2L));

        assertTrue(ack);
        verify(slotMapper, never()).deductStockIfAvailable(anyLong());
        verify(orderMapper, never()).insert(any(BookingOrder.class));
        verify(itemMapper, never()).insert(any(BookingOrderItem.class));
        assertEquals(List.of("lock", "tx-begin", "tx-commit", "unlock"), events);
    }

    @Test
    void duplicateActiveItemInDbIsSkippedWithoutDeductingStock() {
        stubLock(true);
        stubUnlock();
        stubTransactionRunsCallback();
        stubTwoSlots();
        when(itemMapper.countActiveByUserAndSlot(USER_ID, 1L)).thenReturn(1);

        boolean ack = service.persistOrder(ORDER_ID, USER_ID, 1L, 1, DATE, List.of(1L, 2L));

        assertTrue(ack);
        verify(slotMapper, never()).deductStockIfAvailable(anyLong());
        verify(orderMapper, never()).insert(any(BookingOrder.class));
        assertEquals("unlock", events.get(events.size() - 1));
    }

    @Test
    void dbStockShortageMarksWholeTransactionRollbackOnly() {
        stubLock(true);
        stubUnlock();
        stubTransactionRunsCallback();
        stubTwoSlots();
        when(slotMapper.deductStockIfAvailable(1L)).thenReturn(1);
        when(slotMapper.deductStockIfAvailable(2L)).thenReturn(0);

        boolean ack = service.persistOrder(ORDER_ID, USER_ID, 1L, 1, DATE, List.of(1L, 2L));

        assertTrue(ack);
        assertTrue(lastTxStatus.isRollbackOnly(), "连续 2 小时只扣到一个时段时必须整体回滚");
        verify(orderMapper, never()).insert(any(BookingOrder.class));
        assertEquals(List.of("lock", "tx-begin", "tx-rollback", "unlock"), events);
    }

    @Test
    void uniqueKeyViolationIsTreatedAsIdempotentAndLockStillReleased() {
        stubLock(true);
        stubUnlock();
        when(tx.execute(any())).thenThrow(new DuplicateKeyException("uk_user_slot_active"));

        boolean ack = service.persistOrder(ORDER_ID, USER_ID, 1L, 1, DATE, List.of(1L, 2L));

        assertTrue(ack);
        assertEquals(List.of("lock", "unlock"), events);
    }
}
