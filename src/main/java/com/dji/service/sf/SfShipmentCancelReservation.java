package com.dji.service.sf;

import com.dji.entity.SfShipment;
import lombok.Value;

@Value
public class SfShipmentCancelReservation {
    SfShipment shipment;
    boolean callRemoteNow;
}
