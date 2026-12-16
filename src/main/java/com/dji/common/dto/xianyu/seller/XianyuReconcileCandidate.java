package com.dji.common.dto.xianyu.seller;

import lombok.Data;

import java.time.LocalDateTime;

/** Privacy-minimal candidate returned to the Agent for a live status check. */
@Data
public class XianyuReconcileCandidate {
    private String orderNo;
    private String sellerName;
    private String statusVersion;
    private LocalDateTime discoveredAt;
    private String cursor;
}
