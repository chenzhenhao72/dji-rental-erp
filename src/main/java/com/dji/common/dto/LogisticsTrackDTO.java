package com.dji.common.dto;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 新增物流轨迹入参。
 */
@Data
@ApiModel(description = "新增物流轨迹入参")
public class LogisticsTrackDTO {

    @ApiModelProperty("快递单号")
    private String trackingNo;

    @ApiModelProperty("关联订单ID")
    private Long orderId;

    @ApiModelProperty("快递公司代码，如 SF")
    private String companyCode;

    @ApiModelProperty("快递公司名称")
    private String companyName;

    @ApiModelProperty("扫描时间")
    private LocalDateTime scanTime;

    @ApiModelProperty("状态：COLLECTED-揽收, IN_TRANSIT-运输中, DELIVERING-派送中, SIGNED-签收, EXCEPTION-异常")
    private String status;

    @ApiModelProperty("地点")
    private String location;

    @ApiModelProperty("描述")
    private String description;
}
