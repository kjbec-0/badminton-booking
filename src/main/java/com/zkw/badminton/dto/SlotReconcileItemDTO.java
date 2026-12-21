package com.zkw.badminton.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SlotReconcileItemDTO {
    private Long slotId;
    private Long venueId;
    private Integer courtNo;
    private String slotDate;
    private Integer startHour;
    private int totalStock;
    private int dbRemainingStock;
    private Integer redisRemainingStock;
    private int activeOrderItems;
    private int duplicatePairs;
    private boolean balanced;
    private String note;
}
