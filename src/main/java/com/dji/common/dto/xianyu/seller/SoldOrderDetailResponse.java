package com.dji.common.dto.xianyu.seller;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 卖家订单详情响应（对应响应体 data 节点）。
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class SoldOrderDetailResponse {
    private SoldOrderDetailModule module;
    /** 完整原始 data 节点 */
    private JsonNode raw;
    /** 客户实付总额（兼容 amount 口径）。 */
    private BigDecimal paidAmount;
    /** 上游可验证租金；待核对时为 null。 */
    private BigDecimal rentalAmount;
    /** 上游可验证的客户运费；待核对时为 null。 */
    private BigDecimal shippingFee;
    private String amountBreakdownStatus;
    private String amountBreakdownMessage;
}
