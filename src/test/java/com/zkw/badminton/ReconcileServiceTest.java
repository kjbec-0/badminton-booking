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
        when(redis.opsForValue()).thenReturn(valueOps);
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

    private void stubSlot(long id, int active, int dup, String redisStock) {
        when(itemMapper.countActiveBySlotId(id)).thenReturn(active);
        when(itemMapper.countDuplicatesBySlotId(id)).thenReturn(dup);
        when(valueOps.get("slot:stock:" + id)).thenReturn(redisStock);
    }

    @SuppressWarnings("unchecked")
    private static List<SlotReconcileItemDTO> items(Map<String, Object> report) {
        return (List<SlotReconcileItemDTO>) report.get("items");
    }

    @Test
    void consistentSlotsIncludingFullyCanceledOneAreBalanced() {
        when(slotMapper.selectList(any())).thenReturn(List.of(
                slot(1, 100, 97),   // 3 张有效订单
                slot(2, 100, 100)   // 全部取消后库存已归还
        ));
        stubSlot(1, 3, 0, "97");
        stubSlot(2, 0, 0, "100");

        Map<String, Object> report = service.reconcileAll();

        assertEquals(true, report.get("allBalanced"));
        assertEquals(0, report.get("unbalancedSlots"));
        assertEquals(0, report.get("totalOversell"));
        assertEquals(0, report.get("totalDuplicates"));
    }

    @Test
    void redisDriftIsDetectedEvenWhenDbIsBalanced() {
        when(slotMapper.selectList(any())).thenReturn(List.of(slot(1, 100, 97)));
        stubSlot(1, 3, 0, "95");   // Redis 少了 2，意味着取消后 Redis 未归还或脏扣减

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
        when(slotMapper.selectList(any())).thenReturn(List.of(slot(1, 1, 0)));
        stubSlot(1, 3, 2, "0");   // 库存仅 1 却有 3 条有效明细，且 2 组 (user, slot) 重复

        Map<String, Object> report = service.reconcileAll();

        assertEquals(2, report.get("totalOversell"));
        assertEquals(2, report.get("totalDuplicates"));
        assertEquals(false, report.get("allBalanced"));
    }

    @Test
    void unwarmedRedisKeyIsNotTreatedAsMismatch() {
        when(slotMapper.selectList(any())).thenReturn(List.of(slot(1, 50, 50)));
        stubSlot(1, 0, 0, null);

        Map<String, Object> report = service.reconcileAll();

        assertEquals(true, report.get("allBalanced"));
        assertEquals(null, items(report).get(0).getRedisRemainingStock());
    }
}
