package com.zkw.badminton.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zkw.badminton.entity.BookingOrder;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface BookingOrderMapper extends BaseMapper<BookingOrder> {

    /** 条件更新（status=1 -> 2），返回 0 表示订单已被取消，天然防双退。 */
    @Update("UPDATE tb_booking_order SET status = 2 WHERE id = #{orderId} AND status = 1")
    int markCanceled(@Param("orderId") Long orderId);
}
