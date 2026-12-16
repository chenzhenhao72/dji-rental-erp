package com.dji.common.dto;
import lombok.Data;
import javax.validation.constraints.*;
/** Confirmations only. Order, provider identity and original payload remain server-owned. */
@Data
public class CompletionRecoveryContinueDTO {
    @NotBlank private String requestId;
    @NotNull private Long checkId;
    @NotBlank private String recordVersion;
    @NotBlank private String idempotencyKey;
    private Long holderUserId;
    private Boolean deviceRecoveredConfirmed;
    private Boolean originalNotCompletedConfirmed;
}
