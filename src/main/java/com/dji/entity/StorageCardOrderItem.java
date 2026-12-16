package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import java.math.BigDecimal;

/** 存储卡订单商品行。成本字段仅由独立管理员财务接口读取。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("storage_card_order_item")
public class StorageCardOrderItem extends BasePojo {
    private Long orderId;
    private Integer lineNo;
    private String productName;
    private String specification;
    private Integer quantity;
    private BigDecimal salesAmount;
    private BigDecimal unitCost;
    private BigDecimal costAmount;
    private String costNote;
}
