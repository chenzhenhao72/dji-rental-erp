package com.dji.common.vo;

import lombok.Data;

import java.time.LocalDateTime;

/** 闲管家店铺账号对外展示（不回显 AppKey/AppSecret 明文，只给是否已配置）。 */
@Data
public class XianguanjiaAccountVO {
    private Long id;
    private Long platformMerchantId;
    private String platformMerchantName;
    private Long platformId;
    private String platformName;
    /** 与运营商户共用的店铺头像；由同商户闲鱼卖家 Cookie 身份检测刷新。 */
    private String shopAvatarUrl;
    /** 兼容旧客户端，值等于 platformMerchantName。 */
    private String name;
    private String merchantId;
    private Boolean credentialConfigured;
    private Boolean enabled;
    private Boolean syncEnabled;
    private Boolean autoSyncRentalEnabled;
    private LocalDateTime lastSyncTime;
    private Boolean lastSyncSuccess;
    private String lastSyncMessage;
}
