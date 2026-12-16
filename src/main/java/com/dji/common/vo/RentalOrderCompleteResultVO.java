package com.dji.common.vo;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * One closeout result for the local rental order and its strictly associated
 * Niuniu order.  The remote operation is intentionally represented separately
 * because it is irreversible and cannot share a database transaction.
 */
@Data
@AllArgsConstructor
@ApiModel("租赁订单完成结果")
public class RentalOrderCompleteResultVO {

    public static final String NIUNIU_NOT_LINKED = "NOT_LINKED";
    public static final String NIUNIU_COMPLETED = "COMPLETED";
    public static final String NIUNIU_ALREADY_COMPLETED = "ALREADY_COMPLETED";

    @ApiModelProperty("租赁订单ID")
    private Long rentalOrderId;

    @ApiModelProperty("本地订单状态")
    private String rentalOrderStatus;

    @ApiModelProperty("牛牛处理结果：NOT_LINKED、COMPLETED、ALREADY_COMPLETED")
    private String niuniuCloseoutStatus;
}
