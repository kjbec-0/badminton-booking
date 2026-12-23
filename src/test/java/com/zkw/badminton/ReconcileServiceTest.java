package com.zkw.badminton;

import com.zkw.badminton.dto.SlotReconcileItemDTO;
import com.zkw.badminton.entity.CourtSlot;
import com.zkw.badminton.mapper.BookingOrderItemMapper;
import com.zkw.badminton.mapper.CourtSlotMapper;
import com.zkw.badminton.service.ReconcileService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReconcileServiceTest {

    @Mock CourtSlotMapper slotMapper;
    @Mock BookingOrderItemMapper itemMapper;
    @Mock StringRedisTemplate redis;
    @Mock ValueOperations<String, String> valueOps;

    private ReconcileService service;

    @BeforeEach
    void setUp() {
        service = new ReconcileService(slotMapper, itemMapper, redis);
    }

    private CourtSlot slot(long id, int total, int stock) {
        CourtSlot s = new CourtSlot();
        s.setId(id);
        s.setVenueId(1L);
        s.setCourtNo(1);
        s.setSlotDate(LocalDate.of(2026, 12, 22));
        s.setStartHour(18);
        s.setTotalStock(total);
        s.setStock(stock);
        return s;
    }

    @SuppressWarnings("unchecked")
    private static List<SlotReconcileItemDTO> items(Map<String, Object> report) {
        return (List<SlotReconcileItemDTO>) report.get("items");
    }

    @Test
    void consistentSlotsIncludingFullyCanceledOneAreBalanced() {
        when(redis.opsForValue()).thenReturn(valueOps);
        when(slotMapper.selectList(any())).thenReturn(List.of(
                slot(1, 100, 97),   // 3 张有效订单
                slot(2, 100, 100)   // 全部取消后库存已归还
        ));
        when(itemMapper.countActiveGroupBySlot()).thenReturn(List.of(
                new BookingOrderItemMapper.SlotCount(1L, 3)
        ));
        when(itemMapper.countDuplicatesGroupBySlot()).thenReturn(List.of());
        when(valueOps.multiGet(List.of("slot:stock:1", "slot:stock:2"))).thenReturn(List.of("97", "100"));

        Map<String, Object> report = service.reconcileAll();

        assertEquals(true, report.get("allBalanced"));
        assertEquals(0, report.get("unbalancedSlots"));
        assertEquals(0, report.get("totalOversell"));
        assertEquals(0, report.get("totalDuplicates"));
        // 批量校验：无论多少时段，均只触发 1 次 Redis MGET 与 1 次各自 GROUP BY SQL
        verify(valueOps, times(1)).multiGet(anyList());
        verify(itemMapper, times(1)).countActiveGroupBySlot();
        verify(itemMapper, times(1)).countDuplicatesGroupBySlot();
    }

    @Test
    void redisDriftIsDetectedEvenWhenDbIsBalanced() {
        when(redis.opsForValue()).thenReturn(valueOps);
        when(slotMapper.selectList(any())).thenReturn(List.of(slot(1, 100, 97)));
        when(itemMapper.countActiveGroupBySlot()).thenReturn(List.of(
                new BookingOrderItemMapper.SlotCount(1L, 3)
        ));
        when(itemMapper.countDuplicatesGroupBySlot()).thenReturn(List.of());
        when(valueOps.multiGet(List.of("slot:stock:1"))).thenReturn(List.of("95"));   // Redis 少了 2

        Map<String, Object> report = service.reconcileAll();

        assertEquals(false, report.get("allBalanced"));
        assertEquals(1, report.get("unbalancedSlots"));
        SlotReconcileItemDTO item = items(report).get(0);
        assertFalse(item.isBalanced());
        assertTrue(item.getNote().contains("redisBalanced=false"));
        assertTrue(item.getNote().contains("dbBalanced=true"));
    }

    @Test
    void oversellAndDuplicatePairsAreCounted() {
        when(redis.opsForValue()).thenReturn(valueOps);
        when(slotMapper.selectList(any())).thenReturn(List.of(slot(1, 1, 0)));
        when(itemMapper.countActiveGroupBySlot()).thenReturn(List.of(
                new BookingOrderItemMapper.SlotCount(1L, 3)
        ));
        when(itemMapper.countDuplicatesGroupBySlot()).thenReturn(List.of(
                new BookingOrderItemMapper.SlotCount(1L, 2)
        ));
        when(valueOps.multiGet(List.of("slot:stock:1"))).thenReturn(List.of("0"));

        Map<String, Object> report = service.reconcileAll();

        assertEquals(2, report.get("totalOversell"));
        assertEquals(2, report.get("totalDuplicates"));
        assertEquals(false, report.get("allBalanced"));
    }

    @Test
    void unwarmedRedisKeyIsNotTreatedAsMismatch() {
        when(redis.opsForValue()).thenReturn(valueOps);
        when(slotMapper.selectList(any())).thenReturn(List.of(slot(1, 50, 50)));
        when(itemMapper.countActiveGroupBySlot()).thenReturn(List.of());
        when(itemMapper.countDuplicatesGroupBySlot()).thenReturn(List.of());
        when(valueOps.multiGet(List.of("slot:stock:1"))).thenReturn(java.util.Collections.singletonList(null));

        Map<String, Object> report = service.reconcileAll();

        assertEquals(true, report.get("allBalanced"));
        assertEquals(null, items(report).get(0).getRedisRemainingStock());
    }

    @Test
    void emptySlotListSkipsBatchQueriesAndRedisMget() {
        when(slotMapper.selectList(any())).thenReturn(List.of());

        Map<String, Object> report = service.reconcileAll();

        assertEquals(true, report.get("allBalanced"));
        assertEquals(0, report.get("totalSlots"));
        assertTrue(items(report).isEmpty());
        verify(itemMapper, never()).countActiveGroupBySlot();
        verify(itemMapper, never()).countDuplicatesGroupBySlot();
        verify(redis, never()).opsForValue();
    }
}
