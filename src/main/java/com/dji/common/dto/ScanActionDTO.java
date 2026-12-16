package com.dji.common.dto;

import lombok.Data;
import java.math.BigDecimal;
import java.util.List;

/** Values are confirmations, never authority for device identity or order status. */
@Data
public class ScanActionDTO {
    private String requestId;
    private String action;
    private Long expectedEquipmentId;
    private String expectedStatus;
    private String verificationCodeType;
    private String verificationCode;
    private Boolean deviceChecked;
    private Boolean accessoriesChecked;
    private Boolean recipientChecked;
    private Boolean conditionOk;
    private Boolean noFurtherCharges;
    private String inspectionNote;
    private List<String> evidenceUrls;
    private String trackingNoSend;
    private Integer sendEstimateDays;
    private BigDecimal sendCost;
    private String xianguanjiaExpressCode;
    private String xianguanjiaExpressName;
    private Long xianguanjiaSenderAddressId;
    private String returnTrackingNo;
    private Integer returnEstimateDays;
    private Long holderUserId;
}
