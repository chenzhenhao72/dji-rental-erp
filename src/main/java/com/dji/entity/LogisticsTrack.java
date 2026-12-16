package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 物流轨迹记录实体。
 * 当调用官方API查不到时，使用本表记录的数据兜底。
 */
@Data
@TableName("logistics_track")
@EqualsAndHashCode(callSuper = true)
@ApiModel(description = "物流轨迹记录")
public class LogisticsTrack extends BasePojo {

    @ApiModelProperty("快递单号")
    private String trackingNo;

    @ApiModelProperty("关联订单ID")
    private Long orderId;

    @ApiModelProperty("快递公司代码，如 SF（顺丰）")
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
