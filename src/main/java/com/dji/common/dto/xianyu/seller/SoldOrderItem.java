package com.dji.common.dto.xianyu.seller;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

/**
 * 卖家订单列表项。仅解析已确认字段，其余字段保留在原始响应中。
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class SoldOrderItem {
    private SoldOrderCommonData commonData;
    private SoldOrderBuyerInfo buyerInfoVO;
    private SoldOrderPriceInfo priceVO;
    /** 商品信息（真实列表项含 title/itemPicUrl） */
    private SoldOrderItemVO itemVO;
}
