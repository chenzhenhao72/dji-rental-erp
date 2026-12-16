package com.dji.common.vo;

import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@ApiModel(description = "运营计划条目")
public class OpsPlanItemVO {
    private Long benefitRecordId;
    private String benefitOrderNo;
    private java.math.BigDecimal benefitIncome;
    private java.math.BigDecimal benefitPlatformFee;
    private String benefitReviewStatus;

    @ApiModelProperty("订单ID")
    private Long id;

    @ApiModelProperty("订单编号")
    private String orderNo;

    @ApiModelProperty("设备ID")
    private Long equipmentId;

    @ApiModelProperty("设备名称")
    private String equipmentName;

    @ApiModelProperty("设备SN")
    private String equipmentSn;

    @ApiModelProperty("当前持有人类型")
    private String currentHolderType;

    @ApiModelProperty("当前持有人用户ID")
    private Long currentHolderUserId;

    @ApiModelProperty("当前持有人名称")
    private String currentHolderName;

    @ApiModelProperty("来源店铺名称（闲鱼/闲管家订单同步过来的才有）")
    private String sourceShopName;

    @ApiModelProperty("运营平台名称快照")
    private String platformName;

    @ApiModelProperty("运营商户名称快照")
    private String platformMerchantName;

    @ApiModelProperty("免押平台名称快照")
    private String depositPlatformName;

    @ApiModelProperty("免押商户名称快照")
    private String depositPlatformMerchantName;

    @ApiModelProperty("客户名称")
    private String customerName;

    @ApiModelProperty("客户手机号")
    private String customerMobile;

    @ApiModelProperty("客户收货地址")
    private String customerAddress;

    @ApiModelProperty("租期开始")
    private LocalDate startDate;

    @ApiModelProperty("租期结束")
    private LocalDate endDate;

    @ApiModelProperty("订单状态")
    private String status;

    @ApiModelProperty("发货单号")
    private String trackingNoSend;

    @ApiModelProperty("退货单号")
    private String trackingNoReturn;

    @ApiModelProperty("租赁总费用")
    private BigDecimal totalRentalFee;

    @ApiModelProperty("寄件成本")
    private BigDecimal sendCost;

    @ApiModelProperty("配件费")
    private BigDecimal accessoryFee;

    @ApiModelProperty("押金金额（生成牛牛免押码时预填用）")
    private BigDecimal depositAmount;

    @ApiModelProperty("押金方式")
    private String depositType;

    @ApiModelProperty("押金状态")
    private String depositStatus;

    @ApiModelProperty("租赁天数")
    private Integer rentalDays;

    @ApiModelProperty("计划日期（寄出=startDate-sendEstimateDays，寄回=endDate）")
    private LocalDate planDate;

    @ApiModelProperty("是否逾期")
    private boolean overdue;

    @ApiModelProperty("类型：SHIP-寄出, RETURN-寄回")
    private String planType;

    @ApiModelProperty("创建人")
    private String createUserName;

    @ApiModelProperty("订单创建时间")
    private LocalDateTime createTime;

    @ApiModelProperty("预计寄件天数")
    private Integer sendEstimateDays;

    @ApiModelProperty("预计归还天数")
    private Integer returnEstimateDays;

    @ApiModelProperty("履约方式：EXPRESS-邮寄，SELF-自提")
    private String pickupMethod;

    @ApiModelProperty("牛牛免押号")
    private String niuniuDepositNo;

    @ApiModelProperty("牛牛账号快照ID")
    private Long niuniuAccountId;

    @ApiModelProperty("牛牛账号名称快照")
    private String niuniuAccountName;

    @ApiModelProperty("牛牛订单快照ID")
    private Long niuniuSnapshotId;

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
    private LocalDateTime niuniuRiskCheckedAt;

    @ApiModelProperty("发货凭证（JSON数组）")
    private String sendVoucher;

    @ApiModelProperty("收货凭证（JSON数组）")
    private String receiveVoucher;

    @ApiModelProperty("对应寄出/退货轨迹已签收，请处理当前待办")
    private boolean trackSignedHint;

    @ApiModelProperty("同一设备按租期排序的上一个租客订单")
    private AdjacentRenterVO previousRenter;

    @ApiModelProperty("同一设备按租期排序的下一个租客订单")
    private AdjacentRenterVO nextRenter;

    /** 随机配件摘要，形如「备用电池 x2、ND 滤镜 x1」，仓库按此装箱 */
    @ApiModelProperty("随机配件摘要")
    private String accessorySummary;

    /** 非空表示机器已由本单客户直发下一位客户，本单停在退货中等验机 */
    @ApiModelProperty("直发给的下一单ID")
    private Long directShipToOrderId;

    @ApiModelProperty("直发时间")
    private LocalDateTime directShipAt;

    @ApiModelProperty("直发给谁：下一位客户姓名")
    private String directShipToCustomerName;

    @ApiModelProperty("直发给谁：下一单订单号")
    private String directShipToOrderNo;

    @ApiModelProperty("兼容字段：已保存且仍有效的直发计划；无计划时为空")
    private PlannedDirectShipVO plannedDirectShip;

    @ApiModelProperty("本单作为上一单时的有效绿色直发计划")
    private PlannedDirectShipVO plannedOutgoingDirectShip;

    @ApiModelProperty("本单作为下一单时的有效绿色直发计划")
    private PlannedDirectShipVO plannedIncomingDirectShip;
}
