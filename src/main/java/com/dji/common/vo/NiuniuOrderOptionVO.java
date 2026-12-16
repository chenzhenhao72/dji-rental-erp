package com.dji.common.vo;

import lombok.AllArgsConstructor;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 租赁订单表单使用的精简牛牛候选项。
 * externalOrderNo 仅作为选择值传输，前端下拉项不展示该字段。
 */
@Data
@AllArgsConstructor
public class NiuniuOrderOptionVO {

    private Long id;
    private String externalOrderNo;
    private String rentStartTime;
    private String rentEndTime;
    private BigDecimal totalRentPrice;
    private String deviceRemark;
    private String guaranteeStartTime;
    private Integer externalStatus;
    private String customerName;
    private String customerMobileMasked;
    private String receiverName;
    private String receiverMobile;
    private String receiverAddress;
}
