package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.RentalOrderAccessory;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;

@Repository
public interface RentalOrderAccessoryRepository extends BaseMapper<RentalOrderAccessory> {

    /**
     * 统计每个配件当前被占用的数量。
     *
     * <p>占用 = 明细所属订单尚未完结也未取消。这是「建单即占用」口径的落点：
     * 占用与否完全由订单状态决定，不需要任何扣减/回补动作，
     * 也就不存在「扣了忘回补」的脏数据。</p>
     *
     * <p>{@code excludeOrderId} 用于改单场景：编辑中的这张订单自己已占的数量要先排除，
     * 否则运营只是把数量从 2 改成 3，校验时会拿 2 去和库存比，凭空少算一份可用量。</p>
     */
    @Select("<script>"
            + "SELECT roa.accessory_id AS accessoryId, COALESCE(SUM(roa.qty), 0) AS qty "
            + "FROM rental_order_accessory roa "
            + "JOIN rental_order o ON o.id = roa.rental_order_id AND o.delete_status = 0 "
            + "WHERE roa.delete_status = 0 "
            + "  AND o.status NOT IN ('COMPLETED', 'CANCELLED') "
            + "<if test='excludeOrderId != null'> AND roa.rental_order_id != #{excludeOrderId} </if>"
            + "<if test='ids != null and ids.size() > 0'>"
            + "  AND roa.accessory_id IN "
            + "  <foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>"
            + "</if>"
            + " GROUP BY roa.accessory_id"
            + "</script>")
    List<Map<String, Object>> sumOccupied(@Param("ids") List<Long> ids,
                                          @Param("excludeOrderId") Long excludeOrderId);

    @Select("SELECT id, rental_order_id, accessory_id, accessory_name, unit_price, qty, amount, "
            + "create_time, create_user, modify_time, modify_user, delete_status "
            + "FROM rental_order_accessory "
            + "WHERE delete_status = 0 AND rental_order_id = #{orderId} ORDER BY id")
    List<RentalOrderAccessory> findByOrderId(@Param("orderId") Long orderId);

    @Select("<script>"
            + "SELECT id, rental_order_id, accessory_id, accessory_name, unit_price, qty, amount, "
            + "create_time, create_user, modify_time, modify_user, delete_status "
            + "FROM rental_order_accessory "
            + "WHERE delete_status = 0 AND rental_order_id IN "
            + "<foreach collection='orderIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>"
            + " ORDER BY rental_order_id, id"
            + "</script>")
    List<RentalOrderAccessory> findByOrderIds(@Param("orderIds") List<Long> orderIds);
}
