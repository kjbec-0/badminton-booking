package com.zkw.badminton.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zkw.badminton.entity.BookingOrderItem;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface BookingOrderItemMapper extends BaseMapper<BookingOrderItem> {

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    class SlotCount {
        private Long slotId;
        private Integer cnt;
    }

    @Select("SELECT COUNT(1) FROM tb_booking_order_item WHERE slot_id = #{slotId} AND status = 1")
    int countActiveBySlotId(@Param("slotId") Long slotId);

    @Select("SELECT slot_id AS slotId, COUNT(1) AS cnt FROM tb_booking_order_item " +
            "WHERE status = 1 GROUP BY slot_id")
    List<SlotCount> countActiveGroupBySlot();

    @Select("SELECT COUNT(1) FROM tb_booking_order_item WHERE user_id = #{userId} AND slot_id = #{slotId} AND status = 1")
    int countActiveByUserAndSlot(@Param("userId") Long userId, @Param("slotId") Long slotId);

    @org.apache.ibatis.annotations.Update("UPDATE tb_booking_order_item SET status = 2 WHERE order_id = #{orderId} AND status = 1")
    int markCanceledByOrderId(@Param("orderId") Long orderId);

    @Select("SELECT COUNT(1) FROM (" +
            "SELECT user_id, slot_id FROM tb_booking_order_item WHERE slot_id = #{slotId} AND status = 1 " +
            "GROUP BY user_id, slot_id HAVING COUNT(1) > 1" +
            ") t")
    int countDuplicatesBySlotId(@Param("slotId") Long slotId);

    @Select("SELECT slot_id AS slotId, COUNT(1) AS cnt FROM (" +
            "SELECT user_id, slot_id FROM tb_booking_order_item WHERE status = 1 " +
            "GROUP BY user_id, slot_id HAVING COUNT(1) > 1" +
            ") t GROUP BY slot_id")
    List<SlotCount> countDuplicatesGroupBySlot();
}
