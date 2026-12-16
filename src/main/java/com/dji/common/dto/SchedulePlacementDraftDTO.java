package com.dji.common.dto;

import lombok.Data;
import lombok.EqualsAndHashCode;
import javax.validation.Valid;
import java.util.ArrayList;
import java.util.List;

/** Single new-order draft; no persisted order or equipment assignment is accepted here. */
@Data
@EqualsAndHashCode(callSuper = true)
public class SchedulePlacementDraftDTO extends EquipmentRecommendationRequest {
    @Valid
    private List<OrderAccessoryDTO> accessories = new ArrayList<>();
}
