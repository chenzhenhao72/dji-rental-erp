package com.dji.common.dto.xianyu.seller;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 标准化后的卖家订单，为后续数据库同步预留结构。
 * rawPayload 永久保留原始响应，SDK 层不丢失原始金额等信息。
 */
@Data
public class NormalizedSoldOrder {
    private String orderId;
    private String itemId;
    private String buyerId;
    private String buyerNick;
    private String goodsTitle;
    private Integer quantity;
    /** 客户实付总额；兼容旧 amount 字段口径。 */
    private BigDecimal amount;
    /** 已验证的租金；仅此字段可写入 ERP 租赁订单。 */
    private BigDecimal rentalAmount;
    /** 已验证的客户支付运费。 */
    private BigDecimal shippingFee;
    /** VERIFIED / UNRESOLVED：金额拆分是否可被上游明细验证。 */
    private String amountBreakdownStatus;
    /** 待核对或降级的简要原因。 */
    private String amountBreakdownMessage;
    private String orderStatus;
    private String createdAt;
    private String paidAt;
    private String consignAt;
    private String completedAt;
    /** 闲鱼详情账单文案中解析出的租期起始日 */
    private LocalDate rentalStartDate;
    /** 闲鱼详情账单文案中解析出的租期结束日 */
    private LocalDate rentalEndDate;
    /** 闲鱼详情账单文案中解析出的租赁天数 */
    private Integer rentalDays;
    /** 原始租期文案，便于排查闲鱼字段变更 */
    private String rentalPeriodText;
    /** 收件人姓名（闲鱼可能按隐私政策脱敏，如 陈**） */
    private String receiverName;
    /** 收件人手机号（可能脱敏，如 138****1234） */
    private String receiverMobile;
    /** 收件地址（可能脱敏） */
    private String receiverAddress;
    /** 收件信息是否被闲鱼脱敏展示（true=姓名/手机号/地址不完整，需人工在闲鱼后台核对） */
    private Boolean receiverInfoMasked;
    /** 商品封面图（闲鱼 itemVO.itemPicUrl） */
    private String goodsImageUrl;
    private JsonNode rawPayload;
}
