package com.dji.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("rental_order")
public class RentalOrder extends BasePojo {
    // Server-owned mirrors of the canonical benefit record; never accepted as monetary DTO input.
    private Long benefitRecordId;
    private String benefitOrderNo;
    private BigDecimal benefitIncome;
    private BigDecimal benefitPlatformFee;
    private String benefitReviewStatus;
    private Long benefitIncomeUserId;
    private Long benefitFeeUserId;

    /** 当前请求身份的只读能力，不入库、不接受客户端赋权。 */
    @com.baomidou.mybatisplus.annotation.TableField(exist = false)
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    private Boolean completedEditAllowed;

    /** Only this dedicated correction capability is opened; syncReadOnly still protects fulfillment. */
    @TableField(exist = false)
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    private Boolean syncEditAllowed;
    @TableField(exist = false)
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    private String recordVersion;
    @TableField(exist = false)
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    private String equipmentCategoryImageUrl;

    private String orderNo;
    private Long equipmentId;
    private String equipmentSn;
    private String equipmentName;
    private String customerName;
    /** 各来源统一的用户昵称快照。 */
    private String userNickname;
    private String customerMobile;
    private String customerIdCard;
    /** 客户收货地址 */
    private String customerAddress;
    private LocalDate startDate;
    private LocalDate endDate;
    private Integer rentalDays;
    private BigDecimal sendCost;
    private BigDecimal totalRentalFee;

    /**
     * 随机配件合计。
     * <p>冗余字段：明细里能加出来，但订单列表、利润计算、BI 都要用，每次 join 明细不划算。
     * 口径见 {@link com.dji.common.OrderAmounts}。</p>
     */
    private BigDecimal accessoryFee;
    private String depositType;
    private BigDecimal depositAmount;
    private String depositStatus;
    private String niuniuDepositNo;
    /** 牛牛账号快照，避免多个账号出现相同免押号时串单。 */
    private Long niuniuAccountId;
    private String niuniuAccountName;

    private Long niuniuSnapshotId;
    private Long logisticsCompanyId;
    private String logisticsCompanyName;
    private String trackingNoSend;
    private String trackingNoReturn;
    private LocalDateTime sendTime;
    private LocalDateTime returnTime;
    private Integer sendEstimateDays;
    private Integer returnEstimateDays;
    /** 履约方式：EXPRESS-邮寄，SELF-自提。 */
    private String pickupMethod;
    /** 本次请求采用的算法推荐选择，只用于保存期复核，不入库。 */
    @TableField(exist = false)
    private com.dji.common.dto.EquipmentRecommendationSelectionDTO equipmentRecommendation;
    /** 来源批量转入由服务端依据同批卡片重建，不接受普通订单接口输入。 */
    @TableField(exist = false)
    @com.fasterxml.jackson.annotation.JsonIgnore
    private java.util.List<com.dji.common.dto.EquipmentRecommendationRequest.TemporaryOccupancyDTO>
            recommendationTemporaryOccupancies;
    private String status;
    /** 订单进入 CANCELLED 状态的时间；用于延迟清理，不复用可能继续变化的 modify_time。 */
    private LocalDateTime cancelledAt;

    /**
     * 本单机器直发给了哪一张订单（租客直发下一单，验机延迟）。
     * <p>非空表示：机器没回仓库，是从本单客户直接寄给下一位客户的，
     * 所以本单会一直停在退货中等待验机——这个字段是它停在那里的唯一解释。</p>
     */
    private Long directShipToOrderId;

    /** 直发操作时间 */
    private LocalDateTime directShipAt;
    private String remark;
    /** 公开下单客户端幂等键；数据库唯一约束保证跨进程、跨 Redis TTL 不重复落单。 */
    private String idempotencyKey;
    /** 幂等键首次请求的完整业务载荷 SHA-256，用于识别同键异参。 */
    private String idempotencyPayloadHash;
    /** 商品封面图（闲鱼同步订单自带，用于订单列表卡片展示） */
    private String coverImageUrl;
    /** 来源店铺（闲管家/闲鱼多店铺场景下标识具体哪家店，通用字段不局限于闲管家来源） */
    private String sourceShopName;
    /** 闲鱼买家昵称 */
    private String xianyuBuyerNick;
    /** 本单利润 = 总租金 - 快递费 - 免押码服务费 - 软件服务费（闲鱼） */
    private BigDecimal orderProfit;
    /** 免押码服务费（NIUNIU/FREE → 1.6% × 租金） */
    private BigDecimal niuniuCost;
    /** 软件服务费（闲鱼）（非AA开头 → 1.6% × 租金） */
    private BigDecimal cashCost;
    /** 发货凭证（JSON数组，存OSS URL） */
    private String sendVoucher;
    /** 收货凭证（JSON数组，存OSS URL） */
    private String receiveVoucher;
    /** 额外信息（JSON数组，存OSS URL，最多9个文件） */
    private String extraFiles;
    /** 运营平台ID（关联platform表） */
    private Long platformId;
    /** 运营平台名称 */
    private String platformName;
    /** 运营商户快照。 */
    private Long platformMerchantId;
    private String platformMerchantName;
    /** 运营平台手续费率（冗余，下单时的费率） */
    private BigDecimal platformFeeRate;
    /** 免押平台ID（关联deposit_platform表） */
    private Long depositPlatformId;
    /** 免押平台名称 */
    private String depositPlatformName;
    /** 免押商户快照。 */
    private Long depositPlatformMerchantId;
    private String depositPlatformMerchantName;
    /** 免押手续费率（冗余，下单时的费率） */
    private BigDecimal depositFeeRate;
    /** 每张订单固定免押费用快照；历史空值按零处理，不回查平台现价。 */
    private BigDecimal depositFixedFee;

    /** 此单收入归属用户ID */
    private Long incomeUserId;
    /** 快递支出归属用户ID */
    private Long expressUserId;
    /** 软件服务费归属用户ID */
    private Long softwareFeeUserId;
    /** 押金服务费归属用户ID */
    private Long depositFeeUserId;

    /** 推广员ID */
    private Long promoterId;

    /** 推广员姓名 */
    private String promoterName;

    /** 涨价比例（下单时） */
    private BigDecimal promoterMarkupRate;

    /** 佣金比例（下单时） */
    private BigDecimal promoterCommissionRate;

    /** 推广员佣金金额 */
    private BigDecimal promoterCommission;

    /** 推广佣金归属用户ID */
    private Long promoterCommissionUserId;

    /** Provenance set only by the one-time history importer; normal API input is ignored. */
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    private String historySourceSite;
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    private String historySourceTable;
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    private String historySourceId;
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    private String historyImportBatchId;
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    private String historySourceHash;

    /** UI capability derived from the persisted provenance marker, never accepted from clients. */
    @com.fasterxml.jackson.annotation.JsonProperty(access = com.fasterxml.jackson.annotation.JsonProperty.Access.READ_ONLY)
    public boolean isLegacyHistoryReadOnly() {
        return historySourceSite != null && !historySourceSite.trim().isEmpty();
    }

    @TableField(exist = false)
    private boolean niuniuRequired;
    @TableField(exist = false)
    private boolean niuniuUnprotected;
    @TableField(exist = false)
    private boolean scheduleConflict;
    @TableField(exist = false)
    private boolean niuniuSharedRisk;
    @TableField(exist = false)
    private boolean niuniuDeepRisk;
    @TableField(exist = false)
    private LocalDateTime niuniuRiskCheckedAt;
    @TableField(exist = false)
    private Integer niuniuExternalStatus;
    @TableField(exist = false)
    private Integer niuniuExternalOrderStatus;

    /** 随机配件明细，仅在详情/表单场景填充 */
    @TableField(exist = false)
    private java.util.List<RentalOrderAccessory> accessories;
}
