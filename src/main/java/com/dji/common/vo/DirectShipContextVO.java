package com.dji.common.vo;

import io.swagger.annotations.ApiModel;
import lombok.Data;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@Data
@ApiModel(description = "直发执行前的只读排期上下文")
public class DirectShipContextVO {
    private Long equipmentId;
    private String equipmentName;
    private String equipmentSn;
    private PlannedDirectShipVO plan;
    private DirectShipOrderContextVO fromOrder;
    private DirectShipOrderContextVO toOrder;
    private DirectShipOrderContextVO previousOrder;
    private DirectShipOrderContextVO currentOrder;
    private DirectShipOrderContextVO nextOrder;
    private LocalDate handoffStartDate;
    private LocalDate handoffEndDate;
    private boolean executable;
    private String blockedReason;
    private List<Map<String, Object>> timeline;
}
