package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.StorageCardAfterSale;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;
import java.util.List;

@Mapper
@Repository
public interface StorageCardAfterSaleRepository extends BaseMapper<StorageCardAfterSale> {
    @Select("SELECT * FROM storage_card_after_sale WHERE order_id=#{orderId} AND delete_status=0 ORDER BY id")
    List<StorageCardAfterSale> findActiveByOrderId(@Param("orderId") Long orderId);

    @Select("SELECT * FROM storage_card_after_sale WHERE order_id=#{orderId} AND delete_status=0 ORDER BY id FOR UPDATE")
    List<StorageCardAfterSale> findActiveByOrderIdForUpdate(@Param("orderId") Long orderId);

    @Select("SELECT * FROM storage_card_after_sale WHERE id=#{id} AND order_id=#{orderId} AND delete_status=0 FOR UPDATE")
    StorageCardAfterSale findActiveByIdForUpdate(@Param("orderId") Long orderId, @Param("id") Long id);
}
