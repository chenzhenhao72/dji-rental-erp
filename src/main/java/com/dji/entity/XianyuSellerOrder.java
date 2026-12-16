package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 闲鱼卖家中心订单同步快照。
 * 时间字段保留 API 原始值（字符串），避免口径转换造成信息丢失；
 * rawPayload 为完整原始响应 JSON。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("xianyu_seller_order")
public class XianyuSellerOrder extends BasePojo {

    /** 闲鱼卖家订单号（commonData.orderId），业务唯一键 */
    @com.baomidou.mybatisplus.annotation.TableField(updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.NEVER)
    private String businessType;
    @com.baomidou.mybatisplus.annotation.TableField(exist=false)
    private Long benefitRecordId;
    @com.baomidou.mybatisplus.annotation.TableField(exist=false)
    private Long benefitRentalOrderId;
    @com.baomidou.mybatisplus.annotation.TableField(exist=false)
    private String benefitReviewStatus;
    private String orderId;

    /** 所属闲鱼卖家账号 ID（多账号同步） */
    private Long accountId;

    /** 所属闲鱼卖家账号名称（冗余，便于列表展示，无需 join） */
    private String accountName;

    /** 商品 ID */
    private String itemId;

    /** 订单状态原始值 */
    private String orderStatus;

    /** 同步时的查询类型：ALL / NOT_SHIP */
    private String queryCode;

    /** 商品标题 */
    private String title;

    /** 买家 ID */
    private String buyerId;

    /** 买家昵称 */
    private String buyerNick;

    /** 购买数量 */
    private Integer quantity;

    /** 客户实付总额：totalPrice → confirmFee → auctionPrice，兼容旧 amount 字段。 */
    private BigDecimal amount;

    /** 可验证的租金；仅此字段允许转入 ERP 租赁订单。 */
    private BigDecimal rentalAmount;

    /** 客户支付的可验证运费。 */
    private BigDecimal shippingFee;

    /** 金额拆分状态：VERIFIED / UNRESOLVED。 */
    private String amountBreakdownStatus;

    /** 金额待核对或降级原因。 */
    private String amountBreakdownMessage;

    /** 订单创建时间（原始值） */
    private String orderCreateTime;

    /** 付款时间（原始值） */
    private String orderPaidTime;

    /** 发货时间（原始值，来自详情 merchantCommonData.consignTime） */
    private String orderConsignTime;

    /** 完成时间（原始值） */
    private String orderFinishTime;

    /** 闲鱼详情账单中解析的租期起始日 */
    private LocalDate rentalStartDate;

    /** 闲鱼详情账单中解析的租期结束日 */
    private LocalDate rentalEndDate;

    /** 闲鱼详情账单中解析的租赁天数 */
    private Integer rentalDays;

    /** 闲鱼原始租期文案 */
    private String rentalPeriodText;

    /** 收件人姓名（闲鱼可能按隐私政策脱敏，如 陈**） */
    private String receiverName;

    /** 收件人手机号（可能脱敏，如 138****1234） */
    private String receiverMobile;

    /** 收件地址（可能脱敏） */
    private String receiverAddress;

    /** 收件信息是否被闲鱼脱敏展示 */
    private Boolean receiverInfoMasked;

    /** 商品封面图（闲鱼 itemVO.itemPicUrl） */
    private String coverImageUrl;

    /** 关联租赁订单 ID（按 order_no 匹配） */
    private Long rentalOrderId;

    /** 完整原始响应 JSON */
    private String rawPayload;

    /** 最近同步时间 */
    private LocalDateTime lastSyncTime;
}
