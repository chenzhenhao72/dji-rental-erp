package com.dji.common.dto.xianyu;

import lombok.Data;

import java.util.List;

@Data
public class XianyuOrderListRequest {
    private Long authorizeId;
    private Integer orderStatus;
    private Integer refundStatus;
    private List<Long> orderTime;
    private List<Long> payTime;
    private List<Long> consignTime;
    private List<Long> confirmTime;
    private List<Long> refundTime;
    private List<Long> updateTime;
    private Integer pageNo = 1;
    private Integer pageSize = 50;
}
