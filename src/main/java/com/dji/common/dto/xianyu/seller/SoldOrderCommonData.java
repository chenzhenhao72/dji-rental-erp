package com.dji.common.dto.xianyu.seller;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

/**
 * 卖家订单列表项通用数据。未知字段保留在原始响应（raw）中，不在此写死。
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class SoldOrderCommonData {
    private String orderId;
    private String itemId;
    private String orderStatus;
    private String createTime;
    private String paySuccessTime;
    /** 发货时间（真实列表项含此字段） */
    private String consignTime;
    private String finishTime;
}
