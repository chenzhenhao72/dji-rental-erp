package com.dji.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 运营平台 — 记录不同渠道（如闲鱼、小红书等）的手续费率。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("platform")
public class Platform extends BasePojo {

    /** 平台名称 */
    private String name;

    /** 手续费率（小数，如 0.016 表示 1.6%，为0则不扣手续费） */
    private BigDecimal feeRate;

    /** 平台代码（用于订单号识别，如 XIANYU/PRIVATE） */
    private String code;

    /** 备注 */
    private String remark;

    /** 是否默认平台 */
    private Boolean isDefault;

    /** 父平台展示顺序，数值越小越靠前。 */
    private Integer sortOrder;

    /** 平台代码常量 */
    public static final String CODE_XIANYU = "XIANYU";
    /** 闲鱼鱼小铺（通常 1.6%） */
    public static final String CODE_XIANYU_PRO = "XIANYUPRO";
    public static final String CODE_PRIVATE = "PRIVATE";
}