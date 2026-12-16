package com.dji.entity;
import lombok.Data;
import java.time.LocalDateTime;
/** Append-only request identity/payload; terminal success alone clears active exclusion. */
@Data
public class ScanActionJournal {
    private String requestId;
    private Long orderId;
    private Long equipmentId;
    private Long actorId;
    private String action;
    private String payloadHash;
    private String payloadJson;
    private String status;
    private String message;
    private String orderStatus;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private Long activeOrderId;
    private Long activeEquipmentId;
}
