package com.dji.common.dto.xianyu.seller;

import lombok.Data;

/**
 * 卖家订单列表请求参数（mtop.taobao.idle.trade.merchant.sold.get）。
 */
@Data
public class SoldOrderListRequest {
    /** 页码，从 1 开始 */
    private Integer pageNumber = 1;
    /** 每页条数 */
    private Integer rowsPerPage = 20;
    /** 指定订单号（空串表示不指定） */
    private String orderIds = "";
    /** 查询类型：ALL / NOT_SHIP */
    private String queryCode = "ALL";
    /** 高级搜索参数（默认 {}） */
    private String orderSearchParam = "{}";
}
