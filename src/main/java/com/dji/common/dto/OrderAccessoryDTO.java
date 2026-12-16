package com.dji.common.dto;

import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

/**
 * 订单里选中的一项配件。
 *
 * <p>只收配件 ID 和数量，<b>不收单价</b>：单价一律在服务端从档案里读。
 * 让前端传价格等于把定价权交给浏览器，改个请求体就能把配件价改成 0。</p>
 */
@Data
public class OrderAccessoryDTO {

    @ApiModelProperty("配件ID")
    private Long accessoryId;

    @ApiModelProperty("数量")
    private Integer qty;
}
