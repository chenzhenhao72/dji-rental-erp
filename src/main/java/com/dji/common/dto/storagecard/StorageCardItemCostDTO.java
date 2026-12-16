package com.dji.common.dto.storagecard;

import lombok.Data;
import javax.validation.constraints.NotNull;
import java.math.BigDecimal;

@Data
public class StorageCardItemCostDTO {
    @NotNull private Long itemId;
    @NotNull private BigDecimal unitCost;
    private String costNote;
}
