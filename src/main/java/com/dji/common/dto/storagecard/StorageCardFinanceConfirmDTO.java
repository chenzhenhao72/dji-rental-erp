package com.dji.common.dto.storagecard;

import lombok.Data;
import javax.validation.Valid;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import java.util.ArrayList;
import java.util.List;

@Data
public class StorageCardFinanceConfirmDTO {
    @NotNull private Long version;
    @NotNull private Long financialBasisVersion;
    private Boolean confirmCurrentFeeRate;
    @NotBlank private String reason;
    @Valid private List<StorageCardItemCostDTO> itemCosts = new ArrayList<>();
}
