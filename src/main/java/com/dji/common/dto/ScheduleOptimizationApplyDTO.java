package com.dji.common.dto;

import lombok.Data;

import javax.validation.constraints.NotBlank;

@Data
public class ScheduleOptimizationApplyDTO {
    private Long equipmentId;
    /** Required when a server-rebuilt optimization plan contains a customer-to-customer handoff. */
    private Boolean directShipConfirmed;
    @NotBlank(message = "建议版本不能为空")
    private String basisHash;
    @NotBlank(message = "幂等键不能为空")
    @javax.validation.constraints.Size(max=80)
    private String idempotencyKey;
}
