package com.dji.service.scan;
import java.time.LocalDateTime;
/** A known pre-effect exclusion, never an indication that an earlier operation failed. */
public class ScanOperationBusyException extends IllegalStateException {
    private final String requestId;
    private final LocalDateTime occurredAt;
    private final Long orderId;
    private final String action;
    public ScanOperationBusyException(String message){this(message,null,null);}
    public ScanOperationBusyException(String message,String requestId,LocalDateTime occurredAt){
        this(message,requestId,occurredAt,null,null);
    }
    public ScanOperationBusyException(String message,String requestId,LocalDateTime occurredAt,Long orderId,String action){
        super(message);this.requestId=requestId;this.occurredAt=occurredAt;this.orderId=orderId;this.action=action;
    }
    public Long getOrderId(){return orderId;}
    public String getAction(){return action;}
    public String getRequestId(){return requestId;}
    public LocalDateTime getOccurredAt(){return occurredAt;}
}
