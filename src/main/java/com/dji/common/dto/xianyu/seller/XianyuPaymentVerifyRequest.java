package com.dji.common.dto.xianyu.seller;

import lombok.Data;

/** An event-triggered, exact order query; contains no customer or session data. */
@Data
public class XianyuPaymentVerifyRequest {
    private String orderNo;
    private String agentAccountId;
    private String sellerName;
    private String expectedOwnerUsername;
}
