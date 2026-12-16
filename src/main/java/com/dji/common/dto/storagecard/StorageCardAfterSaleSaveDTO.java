package com.dji.common.dto.storagecard;

import lombok.Data;
import javax.validation.constraints.NotBlank;

@Data
public class StorageCardAfterSaleSaveDTO {
    private Long itemId;
    @NotBlank private String issueType;
    private String issueDescription;
    private String returnTrackingNo;
    private Long version;
}
