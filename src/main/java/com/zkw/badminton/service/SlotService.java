package com.zkw.badminton.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.zkw.badminton.common.RedisKeys;
import com.zkw.badminton.entity.CourtSlot;
import com.zkw.badminton.mapper.BookingOrderItemMapper;
import com.zkw.badminton.mapper.CourtSlotMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class SlotService {

    private final CourtSlotMapper courtSlotMapper;
    private final BookingOrderItemMapper orderItemMapper;
    private final StringRedisTemplate stringRedisTemplate;

    public List<CourtSlot> listByVenueAndDate(Long venueId, LocalDate date) {
        return courtSlotMapper.selectList(
                new LambdaQueryWrapper<CourtSlot>()
                        .eq(CourtSlot::getVenueId, venueId)
                        .eq(CourtSlot::getSlotDate, date)
                        .orderByAsc(CourtSlot::getCourtNo, CourtSlot::getStartHour)
        );
    }

    public int preloadAllSlotsToRedis() {
        List<CourtSlot> slots = courtSlotMapper.selectList(null);
        for (CourtSlot s : slots) {
            stringRedisTemplate.opsForValue().set(RedisKeys.slotStock(s.getId()), String.valueOf(s.getStock()));
        }
        log.info("Preloaded {} court slots into Redis", slots.size());
        return slots.size();
    }

    /**
     * 压测重置指定时段的库存、Redis 库存与已购集合（便于重复跑 1000 次抢场压测验证）
     */
    @Transactional(rollbackFor = Exception.class)
    public CourtSlot resetSlotForTest(Long slotId, int capacity) {
        CourtSlot slot = courtSlotMapper.selectById(slotId);
        if (slot == null) {
            return null;
        }
        orderItemMapper.delete(new LambdaQueryWrapper<com.zkw.badminton.entity.BookingOrderItem>()
                .eq(com.zkw.badminton.entity.BookingOrderItem::getSlotId, slotId));

        slot.setTotalStock(capacity);
        slot.setStock(capacity);
        slot.setVersion(0);
        courtSlotMapper.updateById(slot);

        stringRedisTemplate.opsForValue().set(RedisKeys.slotStock(slotId), String.valueOf(capacity));
        stringRedisTemplate.delete(RedisKeys.slotBooked(slotId));
        return slot;
    }
}
