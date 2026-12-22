package com.zkw.badminton.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class CancelBookingResponse {
    private Long orderId;
    private String status;
    /** 已归还库存的时段 ID（升序） */
    private List<Long> slotIds;
    /** Redis 侧实际归还的时段数；小于 slotIds.size() 说明 Redis 与 DB 需对账修复 */
    private int redisReleasedSlots;
}
