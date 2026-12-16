package com.dji.common.dto.xianyu.seller;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

/**
 * 卖家订单详情响应 data.module。
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class SoldOrderDetailModule {
    private SoldOrderDetailBuyerVO merchantBuyerVO;
    private SoldOrderDetailCommonData merchantCommonData;
    private SoldOrderDetailItemVO merchantItemVO;
    private SoldOrderDetailPriceVO merchantPriceVO;
}
