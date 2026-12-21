package com.zkw.badminton.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
public class GrabBookingRequest {
    @NotNull(message = "userId 不能为空")
    private Long userId;

    @NotEmpty(message = "slotIds 不能为空")
    @Size(min = 1, max = 2, message = "一次最多预约连续 2 个时段（2小时）")
    private List<Long> slotIds;
}
