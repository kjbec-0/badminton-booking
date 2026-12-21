package com.zkw.badminton.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@TableName("tb_court_slot")
public class CourtSlot {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long venueId;
    private Integer courtNo;
    private LocalDate slotDate;
    private Integer startHour;
    private Integer endHour;
    private Integer totalStock;
    private Integer stock;
    private BigDecimal price;
    private Integer version;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
