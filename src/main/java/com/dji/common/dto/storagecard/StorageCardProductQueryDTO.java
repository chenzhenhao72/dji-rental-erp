package com.dji.common.dto.storagecard;

import lombok.Data;

@Data
public class StorageCardProductQueryDTO {
    private Long current;
    private Long size;
    private String keyword;
    private Boolean status;
}
