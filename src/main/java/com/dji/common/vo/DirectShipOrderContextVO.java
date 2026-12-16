package com.dji.common.vo;

import io.swagger.annotations.ApiModel;
import lombok.Data;

import java.time.LocalDate;

@Data
@ApiModel(description = "直发上下文中的订单摘要")
public class DirectShipOrderContextVO {
    private Long id;
    private String orderNo;
    private String customerName;
    private String customerMobile;
    private String customerAddress;
    private String status;
    private LocalDate startDate;
    private LocalDate endDate;
    private Integer rentalDays;
    private Integer sendEstimateDays;
    private Integer returnEstimateDays;
    private boolean anonymous;
}
