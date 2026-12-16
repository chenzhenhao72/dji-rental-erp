package com.dji.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("eq_rental_schedule")
public class RentalSchedule extends BasePojo {

    private Long equipmentId;
    @TableField(exist = false)
    private String equipmentName;
    @TableField(exist = false)
    private String equipmentSn;

    private LocalDate startDate;
    private LocalDate endDate;
    private String type;
    private String status;
    private String customerName;
    private String customerMobile;
    private BigDecimal price;
    private BigDecimal deposit;
    private String remark;
}
