package com.dji.service.scan;
import java.time.LocalDateTime;
/** A durable request exists; never expose provider/SQL text to the operator. */
public class ScanPendingReviewException extends IllegalStateException {
    private final String requestId;
    private final LocalDateTime occurredAt;
    private final Long orderId;
    private final String action;
    public ScanPendingReviewException(String requestId, LocalDateTime occurredAt, Throwable cause) {
        this(requestId, occurredAt, null, null, cause);
    }
    public ScanPendingReviewException(String requestId, LocalDateTime occurredAt, Long orderId, String action, Throwable cause) {
        super("完单结果待核对，请保留原请求并由管理员核对处理", cause);
        this.requestId=requestId; this.occurredAt=occurredAt;
        this.orderId=orderId;this.action=action;
    }
    public String getRequestId(){return requestId;}
    public LocalDateTime getOccurredAt(){return occurredAt;}
    public Long getOrderId(){return orderId;}
    public String getAction(){return action;}
}
