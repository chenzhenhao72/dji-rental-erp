package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.time.LocalDate;

/** 推荐选机保存的直发交接边；实际直发后状态由 PLANNED 变为 EXECUTED。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("equipment_direct_ship_plan")
public class EquipmentDirectShipPlan extends BasePojo {
    private Long equipmentId;
    private Long fromOrderId;
    private Long toOrderId;
    private Integer minTransportDays;
    /** 实际执行直发时由运营补录的发出日期；历史计划保持为空。 */
    private LocalDate actualShipDate;
    /** 实际执行直发时由运营确认的到达日期；历史计划保持为空。 */
    private LocalDate expectedDeliveryDate;
    private String status;
    private LocalDateTime actualizedAt;
    private String invalidReason;
}
