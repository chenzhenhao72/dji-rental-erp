package com.dji.common.dto;

import io.swagger.annotations.ApiModelProperty;
import lombok.Data;
import javax.validation.constraints.NotBlank;
import java.math.BigDecimal;

@Data
public class CategoryDTO {

    public interface AddValidator {}
    public interface UpdateValidator {}

    @ApiModelProperty(value = "分类ID", required = false)
    private Long id;

    @NotBlank(message = "分类名称不能为空", groups = AddValidator.class)
    @ApiModelProperty(value = "分类名称", required = true)
    private String name;

    @NotBlank(message = "分类编码不能为空", groups = AddValidator.class)
    @ApiModelProperty(value = "分类编码", required = true)
    private String code;

    @ApiModelProperty(value = "分类描述", required = true)
    private String description;
    @ApiModelProperty(value = "排序号", required = false)
    private Integer sort;
    @ApiModelProperty(value = "状态", required = false)
    private Boolean status;

    @ApiModelProperty(value = "1天租赁价")
    private BigDecimal price1d;

    @ApiModelProperty(value = "3天租赁价")
    private BigDecimal price3d;

    @ApiModelProperty(value = "7天租赁价")
    private BigDecimal price7d;

    @ApiModelProperty(value = "14天套餐价")
    private BigDecimal price14d;

    @ApiModelProperty(value = "30天套餐价")
    private BigDecimal price30d;

    @ApiModelProperty(value = "设备/分类展示图")
    private String image;

    @ApiModelProperty(value = "押金价格")
    private BigDecimal depositPrice;

    @ApiModelProperty(value = "换新价格")
    private BigDecimal exchangePrice;

    @ApiModelProperty(value = "押金金额")
    private BigDecimal depositAmount;

    @ApiModelProperty(value = "客户扫码页机型说明（章节+内容块 JSON）")
    private String guideSections;

    @ApiModelProperty(value = "旧版纯文字使用教程，保留兼容")
    private String usageGuide;

    @ApiModelProperty(value = "旧版纯文字参数建议，保留兼容")
    private String paramTips;
}