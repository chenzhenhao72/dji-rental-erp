package com.dji.common.dto.xianyu.seller;

import lombok.Data;

/** Agent-side cookie refresh request. Never write this DTO to logs or audit details. */
@Data
public class SellerSessionRefreshRequest {
    private String sellerName;
    private String agentAccountId;
    private String cookie;
}
