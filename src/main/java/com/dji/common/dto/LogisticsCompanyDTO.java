package com.dji.common.dto;

import lombok.Data;
import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import javax.validation.constraints.NotBlank;

@Data
public class LogisticsCompanyDTO {

    public interface AddValidator {}
    public interface UpdateValidator {}

    @ApiModelProperty(value = "ID", required = false)
    private Long id;

    @NotBlank(message = "物流公司名称不能为空", groups = AddValidator.class)
    @ApiModelProperty(value = "物流公司名称", required = true)
    private String name;

    @NotBlank(message = "物流公司编码不能为空", groups = AddValidator.class)
    @ApiModelProperty(value = "物流公司编码", required = true)
    private String code;

    @ApiModelProperty(value = "联系人", required = true)
    private String contact;
    @ApiModelProperty(value = "联系电话", required = false)
    private String mobile;
    @ApiModelProperty(value = "地址", required = false)
    private String address;
    @ApiModelProperty(value = "描述", required = false)
    private String description;
    @ApiModelProperty(value = "顺丰查询手机号尾号策略，逗号分隔，CUSTOMER表示客户手机号后四位")
    private String sfPhoneSuffixes;
    @ApiModelProperty(value = "排序号", required = false)
    private Integer sort;
    @ApiModelProperty(value = "状态", required = false)
    private Boolean status;
}
