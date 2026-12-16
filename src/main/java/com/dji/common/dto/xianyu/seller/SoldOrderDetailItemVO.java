package com.dji.common.dto.xianyu.seller;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

/**
 * 卖家订单详情商品信息（module.merchantItemVO）。
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class SoldOrderDetailItemVO {
    private String title;
}
