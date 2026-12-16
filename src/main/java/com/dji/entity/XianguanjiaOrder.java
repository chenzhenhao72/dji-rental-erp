package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 闲管家订单同步快照。
 *
 * <p>字段分三组：</p>
 * <ul>
 *   <li>闲管家开放 API 已确认能拿到的（订单基础信息、去程物流）——正常同步填充；</li>
 *   <li>闲鱼官方租赁 API 才有的（lease_info：租期/押金/归还物流/验货/提醒）——
 *       闲管家公开文档目前没有透传这些字段，先建好列占位，字段值在拿到闲鱼官方
 *       授权、确认闲管家是否透传之前会一直是空，不能假装已同步。</li>
 * </ul>
 * 详见项目文档《闲鱼_闲管家_相机租赁_API对接文档》第 23/29 节。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("xianguanjia_order")
public class XianguanjiaOrder extends BasePojo {

    /** 闲管家订单号（order_no），业务唯一键 */
    private String orderNo;

    /** 所属闲管家店铺账号 ID（多店铺同步） */
    private Long accountId;

    /** 所属闲管家店铺账号名称（冗余，便于列表展示，无需 join） */
    private String accountName;

    // ── 订单基础信息（闲管家 order/list、order/detail 已确认字段）──
    private Integer orderStatus;
    private LocalDateTime orderTime;
    private BigDecimal totalAmount;
    private BigDecimal payAmount;
    private LocalDateTime payTime;
    private Integer refundStatus;
    private String receiverName;
    private String receiverMobile;
    private String receiverAddress;
    private String buyerEid;
    /** 闲鱼买家昵称，转 ERP 订单时写入 rental_order.xianyu_buyer_nick */
    private String buyerNick;
    private String sellerEid;
    private String sellerName;

    // ── 商品信息 ──
    private String itemId;
    private String outerId;
    private String skuText;
    private String title;
    private String coverImageUrl;

    // ── 去程物流（闲管家 order/ship 已确认可发货，回填结果）──
    private String outboundExpressCode;
    private String outboundExpressName;
    private String outboundWaybillNo;
    private LocalDateTime outboundShipTime;

    // ── 以下字段来自闲鱼官方租赁 API 的 lease_info，闲管家公开文档未透传，
    //    需向闲鱼/闲管家确认权限后才会有真实值，见文档第 29 节待确认清单 ──
    private LocalDateTime leaseStartTime;
    private LocalDateTime leaseEndTime;
    private Integer leaseDays;
    private Integer leaseTermType;
    private Long paidDepositAmountCent;
    private Long freePledgeAmountCent;
    private String pledgeOutId;
    private Integer leaseOrderStatus;

    // ── 归还物流（同样依赖 lease_info.retrun_logistics_info，暂未接通）──
    private String returnExpressName;
    private String returnWaybillNo;
    private LocalDateTime returnShipTime;
    private LocalDateTime returnReceivedTime;

    // ── 验货（依赖 alibaba.idle.isv.lease.order.inspection.upload 授权，暂未接通）──
    private String inspectionStatus;
    private Boolean inspectionResult;
    private String inspectionText;
    /** 验货证据图片 media id 列表，JSON 数组字符串 */
    private String inspectionImageIds;
    private Long deductFeeItemProblemCent;
    private Long deductFeeOverTimeCent;
    private LocalDateTime inspectionTime;

    // ── 提醒归还（暂无公开可用接口，见文档第 16 节，仅留字段记录尝试历史）──
    private String returnRemindStatus;
    private String returnRemindChannel;
    private Integer returnRemindCount;
    private LocalDateTime lastReturnRemindTime;

    /** 关联的 ERP 租赁订单 ID（转单后回填） */
    private Long rentalOrderId;

    /** 完整原始响应 JSON，便于排查闲管家实际返回了哪些字段 */
    private String rawPayload;

    /** 闲管家订单列表返回的更新时间；用于还原上游默认列表顺序。 */
    @JsonIgnore
    private LocalDateTime sourceUpdateTime;

    /** 最近同步时间，仅表示本地写入时机，不参与台账排序。 */
    private LocalDateTime lastSyncTime;
}
