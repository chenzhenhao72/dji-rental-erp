package com.dji.common.dto.xianyu.seller;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

/**
 * 卖家订单详情价格信息（module.merchantPriceVO）。
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class SoldOrderDetailPriceVO {
    private String totalPrice;
    private String buyNum;
    /** 上游明确返回的客户运费。 */
    private String postFee;
}
