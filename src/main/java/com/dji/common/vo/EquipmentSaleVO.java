package com.dji.common.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
public class EquipmentSaleVO {
    private Long id;
    private Long equipmentId;
    private String sn;
    private String equipmentName;
    private String categoryName;
    private BigDecimal purchasePrice;
    private BigDecimal salePrice;
    private LocalDateTime soldAt;
    private Boolean syncReadOnly;
    private String syncSource;
    private Long soldBy;
    private String soldByName;
    private String settlementStatus;
    private LocalDate settlementDate;
    private String settlementNote;
}
