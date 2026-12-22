package com.zkw.badminton.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zkw.badminton.entity.BookingOrderItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface BookingOrderItemMapper extends BaseMapper<BookingOrderItem> {

    @Select("SELECT COUNT(1) FROM tb_booking_order_item WHERE slot_id = #{slotId} AND status = 1")
    int countActiveBySlotId(@Param("slotId") Long slotId);

    @Select("SELECT COUNT(1) FROM tb_booking_order_item WHERE user_id = #{userId} AND slot_id = #{slotId} AND status = 1")
    int countActiveByUserAndSlot(@Param("userId") Long userId, @Param("slotId") Long slotId);

    @org.apache.ibatis.annotations.Update("UPDATE tb_booking_order_item SET status = 2 WHERE order_id = #{orderId} AND status = 1")
    int markCanceledByOrderId(@Param("orderId") Long orderId);

    @Select("SELECT COUNT(1) FROM (" +
            "SELECT user_id, slot_id FROM tb_booking_order_item WHERE slot_id = #{slotId} AND status = 1 " +
            "GROUP BY user_id, slot_id HAVING COUNT(1) > 1" +
            ") t")
    int countDuplicatesBySlotId(@Param("slotId") Long slotId);
}
