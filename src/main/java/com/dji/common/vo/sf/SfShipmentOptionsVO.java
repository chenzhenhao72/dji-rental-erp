package com.dji.common.vo.sf;

import com.dji.common.dto.sf.SfAddressDTO;
import lombok.Data;

@Data
public class SfShipmentOptionsVO {
    private boolean enabled;
    private boolean sandbox;
    private Long orderId;
    private String orderNo;
    private String orderStatus;
    private Long senderOwnerUserId;
    private String senderOwnerUsername;
    private SfAddressDTO sender;
    private SfAddressDTO receiver;
    private SfShipmentVO currentShipment;
    private Integer defaultPayMethod = 1;
    private Integer defaultExpressTypeId = 2;
    private boolean defaultInsured;
}
