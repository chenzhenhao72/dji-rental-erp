package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.XianyuSellerOrder;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.springframework.stereotype.Repository;

/**
 * 闲鱼卖家订单同步快照仓库。
 */
@Repository
public interface XianyuSellerOrderRepository extends BaseMapper<XianyuSellerOrder> {

    @Select("SELECT * FROM xianyu_seller_order WHERE id=#{id} AND delete_status=0 FOR UPDATE")
    XianyuSellerOrder lockById(@Param("id") Long id);
    @Select("SELECT * FROM xianyu_seller_order WHERE order_id=#{orderNo} AND delete_status=0 LIMIT 1 FOR UPDATE")
    XianyuSellerOrder lockByOrderNo(@Param("orderNo") String orderNo);

    @Update("UPDATE xianyu_seller_order SET delete_status=0 WHERE id=#{id} AND business_type='BENEFIT' AND delete_status=1")
    int restoreDeletedBenefitById(@Param("id") Long id);

    /** 同步重试时可找回已逻辑删除快照，避免全表唯一订单号阻断重新同步。 */
    @Select("SELECT * FROM xianyu_seller_order WHERE order_id = #{orderId} LIMIT 1")
    XianyuSellerOrder findAnyByOrderId(@Param("orderId") String orderId);

    @Select("SELECT * FROM xianyu_seller_order WHERE order_id = #{orderId} "
            + "AND account_name = #{accountName} AND delete_status = 0 LIMIT 1 FOR UPDATE")
    XianyuSellerOrder findActiveByOrderIdAndAccountNameForUpdate(
            @Param("orderId") String orderId, @Param("accountName") String accountName);

    @Update("UPDATE xianyu_seller_order SET delete_status = 0, rental_order_id = NULL "
            + "WHERE id = #{id} AND delete_status = 1")
    int restoreDeletedById(@Param("id") Long id);
}
