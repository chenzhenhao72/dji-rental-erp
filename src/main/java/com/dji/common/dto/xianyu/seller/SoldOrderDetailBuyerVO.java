package com.dji.common.dto.xianyu.seller;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

/**
 * 卖家订单详情买家信息（module.merchantBuyerVO）。
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class SoldOrderDetailBuyerVO {
    private String userNick;
}
