package com.dji.common.vo;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@ApiModel(description = "运营计划相邻租客订单摘要")
public class AdjacentRenterVO {

    @ApiModelProperty("订单ID")
    private Long id;

    @ApiModelProperty("订单编号")
    private String orderNo;

    @ApiModelProperty("来源店铺名称（闲鱼/闲管家订单同步过来的才有）")
    private String sourceShopName;

    @ApiModelProperty("本相邻订单的运营商户名称快照")
    private String platformMerchantName;

    @ApiModelProperty("客户名称")
    private String customerName;

    @ApiModelProperty("客户手机号")
    private String customerMobile;

    @ApiModelProperty("租期开始")
    private LocalDate startDate;

    @ApiModelProperty("租期结束")
    private LocalDate endDate;

    @ApiModelProperty("订单状态")
    private String status;

    @ApiModelProperty("牛牛免押号")
    private String niuniuDepositNo;

    @ApiModelProperty("牛牛订单状态：0-未生效，1-进行中，2-已完结")
    private Integer niuniuExternalStatus;

    @ApiModelProperty("牛牛订单审核状态")
    private Integer niuniuExternalOrderStatus;

    @ApiModelProperty("是否要求牛牛免押")
    private boolean niuniuRequired;

    @ApiModelProperty("是否尚未完成牛牛免押")
    private boolean niuniuUnprotected;

    @ApiModelProperty("是否存在同设备租期冲突")
    private boolean scheduleConflict;

    @ApiModelProperty("是否存在牛牛共租风险")
    private boolean niuniuSharedRisk;

    @ApiModelProperty("是否存在牛牛深度风控风险")
    private boolean niuniuDeepRisk;

    @ApiModelProperty("牛牛风险最后成功检查时间")
    private java.time.LocalDateTime niuniuRiskCheckedAt;

    @ApiModelProperty("发货快递单号")
    private String trackingNoSend;

    @ApiModelProperty("退货快递单号")
    private String trackingNoReturn;

    @ApiModelProperty("租赁总费用")
    private BigDecimal totalRentalFee;

    @ApiModelProperty("是否与当前订单租期重叠")
    private boolean overlapping;
}
