package com.dji.common.dto;
import lombok.Data;
import javax.validation.Valid;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;
@Data
public class ScheduleDisplacementDTO {
 @Valid @NotNull private EquipmentRecommendationRequest draft;
 @NotNull private Long orderId;
 @NotNull private Long toEquipmentId;
 @NotBlank private String basisHash;
 @Size(max=80) private String idempotencyKey;
 private Boolean confirmed;
}
