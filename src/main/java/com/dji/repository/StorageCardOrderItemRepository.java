package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.StorageCardOrderItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;
import java.util.List;

@Mapper
@Repository
public interface StorageCardOrderItemRepository extends BaseMapper<StorageCardOrderItem> {
    @Select("SELECT * FROM storage_card_order_item WHERE order_id=#{orderId} AND delete_status=0 ORDER BY line_no,id")
    List<StorageCardOrderItem> findActiveByOrderId(@Param("orderId") Long orderId);

    @Select("SELECT * FROM storage_card_order_item WHERE order_id=#{orderId} AND delete_status=0 ORDER BY id FOR UPDATE")
    List<StorageCardOrderItem> findActiveByOrderIdForUpdate(@Param("orderId") Long orderId);
}
