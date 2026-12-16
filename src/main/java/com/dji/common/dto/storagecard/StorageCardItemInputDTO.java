package com.dji.common.dto.storagecard;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import lombok.Data;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

@Data
public class StorageCardItemInputDTO {
    private Long id;
    private Long productId;
    private String productName;
    private String specification;
    private Integer quantity;
    private BigDecimal salesAmount;
    private final Map<String, Object> unsupportedFields = new LinkedHashMap<>();

    @JsonAnySetter
    public void captureUnknown(String key, Object value) { unsupportedFields.put(key, value); }
}
