package com.dji.common.dto.xianguanjia;

import lombok.Data;

import java.util.List;

/**
 * 闲管家订单快照批量同步至租赁订单请求。
 *
 * <p>字段口径跟 {@code SellerOrderSyncToRentalRequest}（闲鱼 Cookie 方案那个）刻意保持一致，
 * 前端"卖家订单模块"那套勾选同步的交互可以原样照抄。</p>
 */
@Data
public class XianguanjiaOrderSyncToRentalRequest {
    /** 指定要同步的闲管家订单号（orderNo）列表；syncAll=true 时忽略 */
    private List<String> orderNos;
    /** 是否同步全部尚未关联租赁订单的快照 */
    private boolean syncAll;
}
