package com.dji.common.dto;

import lombok.Data;
import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
public class RentalOrderDTO {

    private BenefitSelectionDTO benefitSelection;

    public interface AddValidator {}
    public interface UpdateValidator {}

    @ApiModelProperty(value = "订单ID", required = false)
    private Long id;

    @ApiModelProperty(value = "订单编号", required = false)
    private String orderNo;

    @NotNull(message = "请选择设备", groups = AddValidator.class)
    @ApiModelProperty(value = "设备ID", required = true)
    private Long equipmentId;
    @ApiModelProperty(value = "设备序列号", required = true)
    private String equipmentSn;
    @ApiModelProperty(value = "设备名称", required = true)
    private String equipmentName;

    @ApiModelProperty(value = "来源店铺名称（闲鱼/闲管家订单同步过来的才有，手工建单也可以填）", required = false)
    private String sourceShopName;

    @ApiModelProperty(value = "闲鱼买家昵称（同上）", required = false)
    private String xianyuBuyerNick;

    @NotBlank(message = "客户姓名不能为空", groups = AddValidator.class)
    @ApiModelProperty(value = "客户姓名", required = true)
    private String customerName;

    @ApiModelProperty(value = "用户昵称", required = false)
    private String userNickname;

    @ApiModelProperty(value = "客户手机号", required = true)
    private String customerMobile;
    @ApiModelProperty(value = "客户身份证", required = false)
    private String customerIdCard;
    @ApiModelProperty(value = "客户收货地址", required = false)
    private String customerAddress;

    @NotNull(message = "开始日期不能为空", groups = AddValidator.class)
    @ApiModelProperty(value = "开始日期", required = true)
    private LocalDate startDate;

    @NotNull(message = "结束日期不能为空", groups = AddValidator.class)
    @ApiModelProperty(value = "结束日期", required = true)
    private LocalDate endDate;

    @ApiModelProperty(value = "租赁天数", required = true)
    private Integer rentalDays;
    @ApiModelProperty(value = "寄件费用", required = false)
    private BigDecimal sendCost;
    @ApiModelProperty(value = "租赁总费用", required = false)
    private BigDecimal totalRentalFee;

    @ApiModelProperty("随机配件（只传配件ID和数量，单价由服务端从档案取）")
    private java.util.List<OrderAccessoryDTO> accessories;
    @ApiModelProperty(value = "押金方式", required = false)
    private String depositType;
    @ApiModelProperty(value = "押金金额", required = false)
    private BigDecimal depositAmount;
    @ApiModelProperty(value = "押金状态", required = false)
    private String depositStatus;
    @ApiModelProperty(value = "牛牛免押单号", required = false)
    private String niuniuDepositNo;
    @ApiModelProperty(value = "牛牛订单快照ID，关联写入以此为准", required = false)
    private Long niuniuSnapshotId;
    @ApiModelProperty(value = "物流公司ID", required = false)
    private Long logisticsCompanyId;
    @ApiModelProperty(value = "物流公司名称", required = false)
    private String logisticsCompanyName;
    @ApiModelProperty(value = "寄件单号", required = false)
    private String trackingNoSend;
    @ApiModelProperty(value = "闲管家快递公司编码（订单来自闲管家店铺且填了寄件单号时必填，从闲管家快递公司列表选）", required = false)
    private String xianguanjiaExpressCode;
    @ApiModelProperty(value = "闲管家快递公司名称（同上，联动带出，不用手填）", required = false)
    private String xianguanjiaExpressName;
    @ApiModelProperty(value = "闲管家发货地址ID（本系统地址库，选填，不传则退回闲管家后台默认发货地址）", required = false)
    private Long xianguanjiaSenderAddressId;
    @ApiModelProperty(value = "归还单号", required = false)
    private String trackingNoReturn;
    @ApiModelProperty(value = "寄件时间", required = false)
    private LocalDateTime sendTime;
    @ApiModelProperty(value = "归还时间", required = false)
    private LocalDateTime returnTime;
    @ApiModelProperty(value = "预计寄件天数", required = false)
    private Integer sendEstimateDays;
    @ApiModelProperty(value = "预计归还天数", required = false)
    private Integer returnEstimateDays;
    @ApiModelProperty(value = "本次采用的算法推荐交接方案；保存时服务端重新计算复核", required = false)
    private EquipmentRecommendationSelectionDTO equipmentRecommendation;
    @ApiModelProperty(value = "订单状态", required = false)
    private String status;
    @ApiModelProperty(value = "备注", required = false)
    private String remark;
    @ApiModelProperty(value = "发货凭证(JSON数组)", required = false)
    private String sendVoucher;
    @ApiModelProperty(value = "收货凭证(JSON数组)", required = false)
    private String receiveVoucher;
    @ApiModelProperty(value = "额外信息(JSON数组)", required = false)
    private String extraFiles;
    @ApiModelProperty(value = "取件方式(SELF/EXPRESS)", required = false)
    private String pickupMethod;

    @ApiModelProperty(value = "运营平台ID", required = false)
    private Long platformId;

    @ApiModelProperty(value = "运营平台名称", required = false)
    private String platformName;

    @ApiModelProperty(value = "运营商户ID", required = false)
    private Long platformMerchantId;

    @ApiModelProperty(value = "运营商户名称快照", required = false)
    private String platformMerchantName;

    @ApiModelProperty(value = "运营平台手续费率", required = false)
    private BigDecimal platformFeeRate;

    @ApiModelProperty(value = "免押平台ID", required = false)
    private Long depositPlatformId;

    @ApiModelProperty(value = "免押平台名称", required = false)
    private String depositPlatformName;

    @ApiModelProperty(value = "免押商户ID", required = false)
    private Long depositPlatformMerchantId;

    @ApiModelProperty(value = "免押商户名称快照", required = false)
    private String depositPlatformMerchantName;

    @ApiModelProperty(value = "免押手续费率", required = false)
    private java.math.BigDecimal depositFeeRate;

    @ApiModelProperty(value = "每张订单固定免押费用快照（元）", required = false)
    private java.math.BigDecimal depositFixedFee;

    @ApiModelProperty(value = "此单收入归属用户ID", required = false)
    private Long incomeUserId;

    @ApiModelProperty(value = "快递支出归属用户ID", required = false)
    private Long expressUserId;

    @ApiModelProperty(value = "软件服务费归属用户ID", required = false)
    private Long softwareFeeUserId;

    @ApiModelProperty(value = "押金服务费归属用户ID", required = false)
    private Long depositFeeUserId;

    /** 公开下单幂等 key，客户端生成，防止响应丢失后的重复订单 */
    @NotBlank(message = "请提供幂等标识")
    private String idempotencyKey;

    /** 推广码（推广员编号，公开下单用） */
    private String promoterCode;

    @ApiModelProperty(value = "推广员ID", required = false)
    private Long promoterId;

    @ApiModelProperty(value = "推广员姓名", required = false)
    private String promoterName;

    @ApiModelProperty(value = "推广涨价比例", required = false)
    private BigDecimal promoterMarkupRate;

    @ApiModelProperty(value = "推广佣金比例", required = false)
    private BigDecimal promoterCommissionRate;

    @ApiModelProperty(value = "推广佣金归属用户ID", required = false)
    private Long promoterCommissionUserId;

    @ApiModelProperty(value = "完成订单后设备持有人用户ID", required = false)
    private Long holderUserId;
}
