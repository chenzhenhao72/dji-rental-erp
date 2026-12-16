package com.dji.common.vo;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 物流轨迹查询返回结果（统一官方API和本地记录的格式）。
 */
@Data
@ApiModel(description = "物流轨迹节点")
public class LogisticsTrackVO {

    @ApiModelProperty("快递单号")
    private String trackingNo;

    @ApiModelProperty("快递公司名称")
    private String companyName;

    @ApiModelProperty("扫描时间")
    private String scanTime;

    @ApiModelProperty("状态文本")
    private String statusText;

    @ApiModelProperty("状态代码")
    private String statusCode;

    @ApiModelProperty("地点")
    private String location;

    @ApiModelProperty("描述")
    private String description;

    @ApiModelProperty("是否来自本地记录（官方API查不到时使用）")
    private Boolean localRecord;
}
