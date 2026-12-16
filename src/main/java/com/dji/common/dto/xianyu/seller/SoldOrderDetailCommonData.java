package com.dji.common.dto.xianyu.seller;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

/**
 * 卖家订单详情通用数据（module.merchantCommonData）。
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class SoldOrderDetailCommonData {
    private String createTime;
    private String paySuccessTime;
    private String consignTime;
}
