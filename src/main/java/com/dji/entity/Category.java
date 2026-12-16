package com.dji.entity;

import com.baomidou.mybatisplus.annotation.*;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("eq_category")
public class Category extends BasePojo {

    private String name;
    private String code;
    private String description;
    private Integer sort;
    private Boolean status;

    // ═══════════════════════════════════════════════
    //  租赁定价（1天价/3天价/7天价/14天套餐/30天套餐）
    // ═══════════════════════════════════════════════

    @ApiModelProperty(value = "1天租赁价")
    @TableField("price_1d")
    private BigDecimal price1d;

    @ApiModelProperty(value = "3天租赁价")
    @TableField("price_3d")
    private BigDecimal price3d;

    @ApiModelProperty(value = "7天租赁价")
    @TableField("price_7d")
    private BigDecimal price7d;

    @ApiModelProperty(value = "14天套餐价")
    @TableField("price_14d")
    private BigDecimal price14d;

    @ApiModelProperty(value = "30天套餐价")
    @TableField("price_30d")
    private BigDecimal price30d;

    @ApiModelProperty(value = "设备/分类展示图")
    @TableField("image")
    private String image;

    @ApiModelProperty(value = "押金价格")
    @TableField("deposit_price")
    private BigDecimal depositPrice;

    @ApiModelProperty(value = "换新价格")
    @TableField("exchange_price")
    private BigDecimal exchangePrice;

    @ApiModelProperty(value = "押金金额（闲鱼客户用，运行时计算，不存库）")
    @TableField(exist = false)
    private BigDecimal depositAmount;

    @ApiModelProperty(value = "该机型使用教程（客户扫设备二维码可见）")
    @TableField("usage_guide")
    private String usageGuide;

    @ApiModelProperty(value = "该机型推荐参数/调校建议（客户扫设备二维码可见）")
    @TableField("param_tips")
    private String paramTips;

    @ApiModelProperty(value = "客户扫码页机型说明：章节+内容块 JSON，为空时回退到 usageGuide/paramTips")
    @TableField("guide_sections")
    private String guideSections;
}
