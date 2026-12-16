package com.dji.common.vo;
import lombok.Data;
@Data
public class CompletionRecoveryVO {
    private String reasonCode = "ORDER_ACTION_PENDING_REVIEW";
    private String requestId;
    private Long orderId;
    private String action;
    private String occurredAt;
    private String status;
    private Long checkId;
    private String recordVersion;
    private String remoteState;
    private String nextAction;
    private String message;
}
