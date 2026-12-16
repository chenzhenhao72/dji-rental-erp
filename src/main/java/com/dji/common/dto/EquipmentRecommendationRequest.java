package com.dji.common.dto;

import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

import javax.validation.Valid;
import javax.validation.constraints.NotNull;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Data
public class EquipmentRecommendationRequest {
    @NotNull(message = "请选择设备分类")
    private Long categoryId;
    @NotNull(message = "请选择租期开始日")
    private LocalDate startDate;
    @NotNull(message = "请选择租期结束日")
    private LocalDate endDate;
    private String pickupMethod;
    private Integer sendEstimateDays;
    private Integer returnEstimateDays;
    @ApiModelProperty("编辑订单时排除本单")
    private Long excludeOrderId;
    @Valid
    private List<TemporaryOccupancyDTO> temporaryOccupancies = new ArrayList<>();

    @Data
    public static class TemporaryOccupancyDTO {
        private String key;
        @ApiModelProperty("临时卡片实际目标状态；仅正式占档状态参与推荐与保存校验")
        private String status;
        private Long equipmentId;
        private LocalDate startDate;
        private LocalDate endDate;
        private Integer sendEstimateDays;
        private Integer returnEstimateDays;
    }
}
