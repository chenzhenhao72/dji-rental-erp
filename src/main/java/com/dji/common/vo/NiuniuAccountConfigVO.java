package com.dji.common.vo;

import lombok.Data;
import java.time.LocalDateTime;

@Data
public class NiuniuAccountConfigVO {
    private Long id;
    private Long depositPlatformId;
    private String depositPlatformName;
    private Long depositPlatformMerchantId;
    private String depositPlatformMerchantName;
    private boolean enabled;
    private boolean isDefault;
    private java.time.LocalDateTime lastSyncTime;
    private String lastSyncStatus;
    private String lastSyncError;
    private boolean configured;
    private String username;
    private boolean passwordConfigured;
    private String source;
    private LocalDateTime modifyTime;
}
