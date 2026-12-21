package com.zkw.badminton.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@TableName("tb_booking_order_item")
public class BookingOrderItem {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long orderId;
    private Long userId;
    private Long slotId;
    private Long venueId;
    private Integer courtNo;
    private LocalDate slotDate;
    private Integer startHour;
    private BigDecimal price;
    private Integer status;
    private LocalDateTime createdAt;
}
