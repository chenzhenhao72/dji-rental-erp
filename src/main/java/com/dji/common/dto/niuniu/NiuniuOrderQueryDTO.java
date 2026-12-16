package com.dji.common.dto.niuniu;

import lombok.Data;

@Data
public class NiuniuOrderQueryDTO {
    private Long current = 1L;
    private Long size = 10L;
    private String keyword;
    private Integer status;
    private Boolean linked;
    private Long niuniuAccountId;
}
