package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** A single immutable sale fact for a physical equipment unit. */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("eq_equipment_sale")
public class EquipmentSale extends BasePojo {
    @com.baomidou.mybatisplus.annotation.TableField(exist=false)
    @com.fasterxml.jackson.annotation.JsonIgnore
    private String syncSoldByName;
    @com.baomidou.mybatisplus.annotation.TableField(exist=false)
    @com.fasterxml.jackson.annotation.JsonIgnore
    private String syncSettledByName;
    private Long equipmentId;
    private BigDecimal purchasePriceSnapshot;
    private BigDecimal salePrice;
    private LocalDateTime soldAt;
    private Long soldBy;
    private String settlementStatus;
    private LocalDate settlementDate;
    private String settlementNote;
    private LocalDateTime settledAt;
    private Long settledBy;
}
