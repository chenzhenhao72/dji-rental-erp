package com.dji.common.dto.logisticsbill;

import lombok.Data;

import javax.validation.constraints.NotNull;

@Data
public class LogisticsBillBindDTO {
    @NotNull(message = "请选择租赁订单")
    private Long rentalOrderId;
}
