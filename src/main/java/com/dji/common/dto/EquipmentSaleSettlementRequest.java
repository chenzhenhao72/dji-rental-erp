package com.dji.common.dto;

import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import java.time.LocalDate;

@Data
public class EquipmentSaleSettlementRequest {
    @NotNull(message = "请选择结算日期")
    private LocalDate settlementDate;
    @NotBlank(message = "请填写结算备注或凭证")
    private String settlementNote;
}
