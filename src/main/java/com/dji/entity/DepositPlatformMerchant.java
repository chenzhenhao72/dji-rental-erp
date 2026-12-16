package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/** 免押平台下的实际结算商户。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("deposit_platform_merchant")
public class DepositPlatformMerchant extends BasePojo {
    private Long depositPlatformId;
    private String name;
    private BigDecimal feeRate;
    private String remark;
    private Long ownerUserId;
    private Boolean isDefault;

    @TableField(exist = false)
    private String ownerUserName;
}
