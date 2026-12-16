package com.dji.common.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 闲鱼卖家账号展示视图（不返回原始 Cookie，仅返回是否已配置）。
 */
@Data
public class XianyuSellerAccountVO {
    private java.util.List<String> benefitItemIds;
    private Long id;
    private Long platformMerchantId;
    private String platformMerchantName;
    private Long platformId;
    private String platformName;
    /** 运营商户的店铺头像；Cookie 身份检测成功时由上游店铺资料刷新。 */
    private String shopAvatarUrl;
    /** 兼容旧客户端，值等于 platformMerchantName。 */
    private String name;
    private boolean cookieConfigured;
    private LocalDateTime cookieUpdatedTime;
    private String sessionStatus;
    private LocalDateTime sessionCheckedTime;
    private String sessionErrorCode;
    private Boolean enabled;
    private Boolean syncEnabled;
    private Boolean autoSyncRentalEnabled;
    private LocalDateTime lastSyncTime;
    private Boolean lastSyncSuccess;
    private String lastSyncMessage;
}
