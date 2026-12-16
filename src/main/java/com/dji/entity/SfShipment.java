package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sf_shipment")
public class SfShipment extends BasePojo {
    private Long rentalOrderId;
    private String sfOrderId;
    private String environment;
    private String status;
    private String requestHash;
    private String senderSnapshotJson;
    private String receiverSnapshotJson;
    private String requestPayloadJson;
    private String responsePayloadJson;
    private String waybillNo;
    private Integer filterResult;
    private String trackingFillStatus;
    private String errorCode;
    private String errorMessage;
    private Integer payMethod;
    private Integer expressTypeId;
    private BigDecimal weightKg;
    private BigDecimal insuredValue;
    private LocalDateTime pickupStartTime;
    private LocalDateTime pickupEndTime;
    private LocalDateTime submittedAt;
    private LocalDateTime resolvedAt;
    private LocalDateTime cancelledAt;
    private Integer verifyAttempts;
}
