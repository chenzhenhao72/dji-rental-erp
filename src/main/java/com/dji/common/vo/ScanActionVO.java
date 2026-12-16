package com.dji.common.vo;
import lombok.Data;
@Data
public class ScanActionVO {
    private String requestId;
    private Long orderId;
    private String action;
    private String status;
    private String message;
    private String orderStatus;
    private String reasonCode;
    private String blockedRequestId;
    private String occurredAt;
    private Long recoveryOrderId;
    private String recoveryAction;
    public ScanActionVO(String requestId,Long orderId,String action,String status,String message,String orderStatus) {
        this.requestId=requestId;this.orderId=orderId;this.action=action;this.status=status;this.message=message;this.orderStatus=orderStatus;
    }
}
