package com.dji.common.vo;

import lombok.AllArgsConstructor;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 牛牛订单页人工关联使用的租赁订单候选项。 */
@Data
@AllArgsConstructor
public class NiuniuRentalOrderCandidateVO {

    private Long id;
    private String orderNo;
    private String customerName;
    private String equipmentName;
    private LocalDate startDate;
    private LocalDate endDate;
    private BigDecimal totalRentalFee;
    private boolean amountMatched;
    private boolean periodMatched;
    private boolean exactMatched;
}
