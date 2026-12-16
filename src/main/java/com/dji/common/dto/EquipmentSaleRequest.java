package com.dji.common.dto;

import lombok.Data;

import javax.validation.constraints.DecimalMin;
import javax.validation.constraints.NotNull;
import java.math.BigDecimal;

@Data
public class EquipmentSaleRequest {
    @NotNull(message = "请输入卖出金额")
    @DecimalMin(value = "0.01", message = "卖出金额必须大于 0")
    private BigDecimal salePrice;
}
