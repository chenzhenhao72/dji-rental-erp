package com.dji.common.dto;

import lombok.Data;
import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import javax.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.LocalDate;

@Data
public class RentalScheduleDTO {

    public interface AddValidator {}
    public interface UpdateValidator {}

    @ApiModelProperty(value = "ID", required = false)
    private Long id;

    @NotNull(message = "请选择设备", groups = AddValidator.class)
    @ApiModelProperty(value = "设备ID", required = true)
    private Long equipmentId;

    @NotNull(message = "开始日期不能为空", groups = AddValidator.class)
    @ApiModelProperty(value = "开始日期", required = true)
    private LocalDate startDate;

    @NotNull(message = "结束日期不能为空", groups = AddValidator.class)
    @ApiModelProperty(value = "结束日期", required = true)
    private LocalDate endDate;

    @ApiModelProperty(value = "类型", required = true)
    private String type;
    @ApiModelProperty(value = "状态", required = false)
    private String status;
    @ApiModelProperty(value = "客户姓名", required = false)
    private String customerName;
    @ApiModelProperty(value = "客户手机号", required = false)
    private String customerMobile;
    @ApiModelProperty(value = "租金", required = false)
    private BigDecimal price;
    @ApiModelProperty(value = "押金", required = false)
    private BigDecimal deposit;
    @ApiModelProperty(value = "备注", required = false)
    private String remark;
}