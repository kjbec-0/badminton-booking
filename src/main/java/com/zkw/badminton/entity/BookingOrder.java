package com.zkw.badminton.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@TableName("tb_booking_order")
public class BookingOrder {
    @TableId(type = IdType.INPUT)
    private Long id;
    private Long userId;
    private Long venueId;
    private Integer courtNo;
    private LocalDate slotDate;
    private Integer slotCount;
    private BigDecimal totalAmount;
    private Integer status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
