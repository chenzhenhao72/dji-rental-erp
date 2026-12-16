package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/**
 * 订单随机配件明细。
 *
 * <p>名称和单价都是<b>下单当时的快照</b>。配件改名或调价之后，历史订单必须还原成当时的样子，
 * 否则对账和客诉都说不清——这类明细行是凭证，不是对档案的引用。</p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("rental_order_accessory")
public class RentalOrderAccessory extends BasePojo {

    private Long rentalOrderId;

    /** 仍保留配件 ID：算可用量、按配件反查订单都要用 */
    private Long accessoryId;

    /** 下单时的配件名称快照 */
    private String accessoryName;

    /** 下单时的单价快照 */
    private BigDecimal unitPrice;

    private Integer qty;

    /** 小计 = 单价 × 数量 */
    private BigDecimal amount;
}
