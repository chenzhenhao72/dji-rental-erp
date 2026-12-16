package com.dji.common.dto;
import lombok.Data;
import javax.validation.constraints.NotBlank;
@Data
public class CompletionRecoveryCheckDTO {
    @NotBlank private String requestId;
}
