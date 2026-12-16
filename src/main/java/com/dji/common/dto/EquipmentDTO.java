package com.dji.common.dto;

import lombok.Data;
import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.LocalDate;

@Data
public class EquipmentDTO {

    public interface AddValidator {}
    public interface UpdateValidator {}

    @ApiModelProperty(value = "设备ID", required = false)
    private Long id;

    @NotBlank(message = "序列号不能为空", groups = AddValidator.class)
    @ApiModelProperty(value = "设备序列号", required = true)
    private String sn;

    @NotNull(message = "请选择分类", groups = {AddValidator.class, UpdateValidator.class})
    @ApiModelProperty(value = "分类ID", required = true)
    private Long categoryId;

    @NotBlank(message = "设备名称不能为空", groups = {AddValidator.class, UpdateValidator.class})
    @ApiModelProperty(value = "设备名称", required = true)
    private String name;

    @ApiModelProperty(value = "当前持有人类型(EMPLOYEE/CUSTOMER)", required = false)
    private String currentHolderType;

    @ApiModelProperty(value = "当前持有人用户ID", required = false)
    private Long currentHolderUserId;

    @ApiModelProperty(value = "当前持有人名称", required = false)
    private String currentHolderName;

    @ApiModelProperty(value = "设备状态", required = true)
    private String status;
    @ApiModelProperty(value = "激活日期", required = false)
    private LocalDate activateDate;
    @ApiModelProperty(value = "保修开始", required = false)
    private LocalDate warrantyStart;
    @ApiModelProperty(value = "保修结束", required = false)
    private LocalDate warrantyEnd;
    @ApiModelProperty(value = "购买日期", required = false)
    private LocalDate purchaseDate;
    @ApiModelProperty(value = "购买价格", required = false)
    private BigDecimal price;
    @ApiModelProperty(value = "购买方用户ID；服务端按用户档案派生购买方名称", required = false)
    private Long purchaserUserId;
    /**
     * 仅用于旧客户端读取兼容；新增、编辑时服务端不信任该字段，统一由 purchaserUserId 派生。
     */
    @ApiModelProperty(value = "购买方名称快照（只读兼容字段）", required = false)
    private String purchaser;
    @ApiModelProperty(value = "设备描述", required = false)
    private String description;
}
