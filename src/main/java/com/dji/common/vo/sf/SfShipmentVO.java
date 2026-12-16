package com.dji.common.vo.sf;

import com.dji.entity.SfShipment;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
public class SfShipmentVO {
    private Long id;
    private Long rentalOrderId;
    private String sfOrderId;
    private String environment;
    private String status;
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
    private LocalDateTime createTime;
    private LocalDateTime cancelledAt;

    public static SfShipmentVO from(SfShipment entity) {
        if (entity == null) return null;
        SfShipmentVO value = new SfShipmentVO();
        value.setId(entity.getId());
        value.setRentalOrderId(entity.getRentalOrderId());
        value.setSfOrderId(entity.getSfOrderId());
        value.setEnvironment(entity.getEnvironment());
        value.setStatus(entity.getStatus());
        value.setWaybillNo(entity.getWaybillNo());
        value.setFilterResult(entity.getFilterResult());
        value.setTrackingFillStatus(entity.getTrackingFillStatus());
        value.setErrorCode(entity.getErrorCode());
        value.setErrorMessage(entity.getErrorMessage());
        value.setPayMethod(entity.getPayMethod());
        value.setExpressTypeId(entity.getExpressTypeId());
        value.setWeightKg(entity.getWeightKg());
        value.setInsuredValue(entity.getInsuredValue());
        value.setPickupStartTime(entity.getPickupStartTime());
        value.setPickupEndTime(entity.getPickupEndTime());
        value.setCreateTime(entity.getCreateTime());
        value.setCancelledAt(entity.getCancelledAt());
        return value;
    }
}
