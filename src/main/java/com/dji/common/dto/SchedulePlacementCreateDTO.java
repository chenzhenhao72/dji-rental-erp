package com.dji.common.dto;

import com.dji.common.vo.SchedulePlacementPreviewVO;
import lombok.Data;
import javax.validation.Valid;
import javax.validation.constraints.*;
import javax.validation.groups.ConvertGroup;
import javax.validation.groups.Default;

@Data
public class SchedulePlacementCreateDTO {
    @Valid @NotNull
    @ConvertGroup(from = Default.class, to = RentalOrderDTO.AddValidator.class)
    private RentalOrderDTO order;
    @Valid @NotNull private SchedulePlacementDraftDTO draft;
    @Valid @NotNull private SchedulePlacementPreviewVO.Plan plan;
    @NotNull private Boolean confirmed;
    @NotBlank @Size(max = 80) @Pattern(regexp = "[A-Za-z0-9._:-]{1,80}") private String idempotencyKey;
}
