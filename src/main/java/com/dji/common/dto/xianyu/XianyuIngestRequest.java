package com.dji.common.dto.xianyu;

import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

@Data
public class XianyuIngestRequest {
    /** ERP 唯一订单号；兼容旧 Agent JSON 字段 xianyuOrderNo */
    @JsonAlias("xianyuOrderNo")
    private String orderNo;
    private LocalDate startDate;
    private LocalDate endDate;
    private Integer rentalDays;
    private String chatId;

    /**
     * Agent 侧已确认「已付款待发货」。当 Goofish 开放平台拉单失败时，
     * 允许用下方快照字段直接入库（Cookie 详情 / IM 卡片）。
     */
    private Boolean agentPaidConfirmed;
    private String equipmentName;
    private String customerName;
    private String customerMobile;
    private String address;
    /** Agent 会话确认的收货城市，用于寄回时效 */
    private String city;
    private BigDecimal totalRentalFee;
    private BigDecimal depositAmount;
    private String buyerNick;
    /** 闲鱼店铺名（Agent 侧 account_config.name），店铺有多个时用来区分订单来源 */
    @JsonAlias({"shopName", "accountName"})
    private String sellerName;

    /** Optional assertion of merchant income owner; never an operator assignment. */
    private String expectedOwnerUsername;
    private String itemId;
    private String remark;
    private String source;
    /** Cookie 详情精简摘要，写入备注便于核对 */
    private Map<String, Object> rawSummary;
    /** Agent 按收货地确认的寄出时效（天） */
    private Integer sendEstimateDays;
    /** Agent 按收货地确认的寄回时效（天） */
    private Integer returnEstimateDays;
}
