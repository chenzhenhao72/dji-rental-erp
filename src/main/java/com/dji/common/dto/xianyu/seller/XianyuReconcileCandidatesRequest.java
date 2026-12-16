package com.dji.common.dto.xianyu.seller;

import lombok.Data;

@Data
public class XianyuReconcileCandidatesRequest {
    private String agentAccountId;
    private String sellerName;
    private Integer limit;
    /** Opaque to clients; currently the last returned seller-order row ID. */
    private String cursor;
}
