package com.dji.common.dto.sourceorder;

import lombok.Data;
import java.util.List;

@Data
public class SourceOrderImportPreviewRequest {
    private List<SourceOrderImportItemDTO> items;
}
