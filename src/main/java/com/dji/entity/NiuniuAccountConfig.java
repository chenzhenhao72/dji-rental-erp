package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("niuniu_account_config")
public class NiuniuAccountConfig extends BasePojo {
    private String username;
    private String passwordCiphertext;
    private Long depositPlatformMerchantId;
    private Boolean enabled;
    private Boolean isDefault;
    private java.time.LocalDateTime lastSyncTime;
    private String lastSyncStatus;
    private String lastSyncError;
    private Long tokenVersion;
}
