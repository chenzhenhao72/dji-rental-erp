package com.dji.common.vo;

import lombok.Data;

@Data
public class NiuniuMerchantOptionVO {
    private Long depositPlatformId;
    private String depositPlatformName;
    private Long depositPlatformMerchantId;
    private String depositPlatformMerchantName;
    private boolean occupied;
}
