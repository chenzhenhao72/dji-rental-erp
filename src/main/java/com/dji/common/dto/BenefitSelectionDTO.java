package com.dji.common.dto;
import lombok.Data;
@Data public class BenefitSelectionDTO {
    private Boolean enabled;
    private Long sourceSnapshotId;
    /** Existing-link changes require explicit UI confirmation. */
    private Boolean confirmed;
}
