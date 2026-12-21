package com.zkw.badminton.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class GrabBookingResponse {
    private Long orderId;
    private String status;
    private List<Long> slotIds;
}
