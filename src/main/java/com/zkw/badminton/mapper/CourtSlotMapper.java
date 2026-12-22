package com.zkw.badminton.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zkw.badminton.entity.CourtSlot;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface CourtSlotMapper extends BaseMapper<CourtSlot> {

    @Update("UPDATE tb_court_slot SET stock = stock - 1, version = version + 1 " +
            "WHERE id = #{slotId} AND stock > 0")
    int deductStockIfAvailable(@Param("slotId") Long slotId);

    @Update("UPDATE tb_court_slot SET stock = stock + 1, version = version + 1 " +
            "WHERE id = #{slotId} AND stock < total_stock")
    int restoreStock(@Param("slotId") Long slotId);
}
