package com.dji.common.dto.sourceorder;

import lombok.Data;
import java.util.List;

@Data
public class SourceOrderImportConfirmRequest {
    private String idempotencyKey;
    private List<SourceOrderImportConfirmItemDTO> items;
}
