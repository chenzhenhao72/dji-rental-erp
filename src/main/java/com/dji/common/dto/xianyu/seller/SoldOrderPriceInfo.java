package com.dji.common.dto.xianyu.seller;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

/**
 * 卖家订单列表项价格信息。金额优先级：totalPrice → confirmFee → auctionPrice。
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class SoldOrderPriceInfo {
    private String totalPrice;
    private String confirmFee;
    private String auctionPrice;
    /** 购买数量（真实列表项含此字段） */
    private String buyNum;
    private String discountFee;
    private String postFee;
    private String refundFee;
}
