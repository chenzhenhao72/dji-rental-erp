package com.dji.common.dto.niuniu;

import lombok.Data;

import javax.validation.constraints.NotNull;

@Data
public class NiuniuOrderLinkDTO {
    @NotNull(message = "请选择租赁订单")
    private Long rentalOrderId;
}
