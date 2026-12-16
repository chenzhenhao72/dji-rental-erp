package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.XianguanjiaOrder;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.springframework.stereotype.Repository;

/**
 * 闲管家订单快照仓库。
 */
@Repository
public interface XianguanjiaOrderRepository extends BaseMapper<XianguanjiaOrder> {

    @Select("SELECT * FROM xianguanjia_order WHERE delete_status = 0 AND order_no = #{orderNo} LIMIT 1")
    XianguanjiaOrder findByOrderNo(@Param("orderNo") String orderNo);

    /** 历史快照重同步时恢复原快照，而非因唯一订单号插入失败。 */
    @Select("SELECT * FROM xianguanjia_order WHERE order_no = #{orderNo} LIMIT 1")
    XianguanjiaOrder findAnyByOrderNo(@Param("orderNo") String orderNo);

    @Update("UPDATE xianguanjia_order SET delete_status = 0, rental_order_id = NULL "
            + "WHERE id = #{id} AND delete_status = 1")
    int restoreDeletedById(@Param("id") Long id);

    /** 反查一张租赁订单是否来自闲管家（供发货/完结联动判断，不能用 sourceShopName 文本猜——那个闲鱼 Cookie 方案也会写）。 */
    @Select("SELECT * FROM xianguanjia_order WHERE delete_status = 0 AND rental_order_id = #{rentalOrderId} LIMIT 1")
    XianguanjiaOrder findByRentalOrderId(@Param("rentalOrderId") Long rentalOrderId);
}
