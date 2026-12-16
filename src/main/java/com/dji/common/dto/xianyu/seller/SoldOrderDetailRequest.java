package com.dji.common.dto.xianyu.seller;

import lombok.Data;

/**
 * 卖家订单详情请求参数（mtop.taobao.idle.trade.merchant.full.info）。
 */
@Data
public class SoldOrderDetailRequest {
    /** 闲鱼订单号 */
    private String tid;
}
