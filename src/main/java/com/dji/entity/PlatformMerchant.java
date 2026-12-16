package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/** 运营平台下的实际结算商户。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("platform_merchant")
public class PlatformMerchant extends BasePojo {
    private Long platformId;
    private String name;
    /** 店铺头像，由已绑定的闲鱼卖家 Cookie 身份检测增量刷新。 */
    private String shopAvatarUrl;
    private BigDecimal feeRate;
    private String remark;
    private Long ownerUserId;
    private Boolean isDefault;

    @TableField(exist = false)
    private String ownerUserName;
}
