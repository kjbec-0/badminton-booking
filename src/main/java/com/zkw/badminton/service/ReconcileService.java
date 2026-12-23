package com.zkw.badminton.service;

import com.zkw.badminton.common.RedisKeys;
import com.zkw.badminton.dto.SlotReconcileItemDTO;
import com.zkw.badminton.entity.CourtSlot;
import com.zkw.badminton.mapper.BookingOrderItemMapper;
import com.zkw.badminton.mapper.CourtSlotMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 库存与订单对账服务：
 * 校验 total_stock == db_remaining_stock + active_order_items == redis_remaining_stock + active_order_items
 * 以及 duplicate_pairs == 0（零超卖、零重复预约）。
 */
@Service
@RequiredArgsConstructor
public class ReconcileService {

    private final CourtSlotMapper courtSlotMapper;
    private final BookingOrderItemMapper orderItemMapper;
    private final StringRedisTemplate stringRedisTemplate;

    public Map<String, Object> reconcileAll() {
        List<CourtSlot> slots = courtSlotMapper.selectList(null);
        List<SlotReconcileItemDTO> items = new ArrayList<>(slots.size());
        int unbalancedCount = 0;
        int totalDuplicates = 0;
        int totalOversell = 0;

        if (!slots.isEmpty()) {
            // 批量聚合替代按时段 N+1 查询：2 次 GROUP BY SQL + 1 次 Redis MGET
            Map<Long, Integer> activeMap = toCountMap(orderItemMapper.countActiveGroupBySlot());
            Map<Long, Integer> dupMap = toCountMap(orderItemMapper.countDuplicatesGroupBySlot());
            List<String> redisKeys = slots.stream().map(s -> RedisKeys.slotStock(s.getId())).toList();
            List<String> redisVals = stringRedisTemplate.opsForValue().multiGet(redisKeys);

            for (int idx = 0; idx < slots.size(); idx++) {
                CourtSlot s = slots.get(idx);
                int activeItems = activeMap.getOrDefault(s.getId(), 0);
                int dupPairs = dupMap.getOrDefault(s.getId(), 0);
                String redisVal = (redisVals != null && idx < redisVals.size()) ? redisVals.get(idx) : null;
                Integer redisRemaining = redisVal == null ? null : Integer.valueOf(redisVal);

                boolean dbBalanced = (s.getStock() + activeItems == s.getTotalStock()) && s.getStock() >= 0;
                boolean redisBalanced = (redisRemaining == null)
                        || ((redisRemaining + activeItems == s.getTotalStock()) && redisRemaining >= 0);
                boolean balanced = dbBalanced && redisBalanced && dupPairs == 0;

                if (!balanced) {
                    unbalancedCount++;
                }
                if (activeItems > s.getTotalStock()) {
                    totalOversell += (activeItems - s.getTotalStock());
                }
                totalDuplicates += dupPairs;

                String note = balanced ? "OK" : String.format(
                        "dbBalanced=%s, redisBalanced=%s, dupPairs=%d", dbBalanced, redisBalanced, dupPairs
                );
                items.add(SlotReconcileItemDTO.builder()
                        .slotId(s.getId())
                        .venueId(s.getVenueId())
                        .courtNo(s.getCourtNo())
                        .slotDate(s.getSlotDate().toString())
                        .startHour(s.getStartHour())
                        .totalStock(s.getTotalStock())
                        .dbRemainingStock(s.getStock())
                        .redisRemainingStock(redisRemaining)
                        .activeOrderItems(activeItems)
                        .duplicatePairs(dupPairs)
                        .balanced(balanced)
                        .note(note)
                        .build());
            }
        }

        Map<String, Object> report = new HashMap<>();
        report.put("totalSlots", slots.size());
        report.put("unbalancedSlots", unbalancedCount);
        report.put("totalOversell", totalOversell);
        report.put("totalDuplicates", totalDuplicates);
        report.put("allBalanced", unbalancedCount == 0);
        report.put("items", items);
        return report;
    }

    private static Map<Long, Integer> toCountMap(List<BookingOrderItemMapper.SlotCount> rows) {
        Map<Long, Integer> map = new HashMap<>();
        if (rows != null) {
            for (BookingOrderItemMapper.SlotCount r : rows) {
                if (r != null && r.getSlotId() != null) {
                    map.put(r.getSlotId(), r.getCnt() == null ? 0 : r.getCnt());
                }
            }
        }
        return map;
    }
}
