package com.dji.common.dto.xianyu.seller;

import lombok.Data;

import java.util.List;

/**
 * 卖家订单同步至租赁订单请求。
 */
@Data
public class SellerOrderSyncToRentalRequest {
    /** 指定要同步的闲鱼订单号列表；syncAll=true 时忽略 */
    private List<String> orderIds;
    /** 是否同步全部尚未关联租赁订单的快照 */
    private boolean syncAll;
}
