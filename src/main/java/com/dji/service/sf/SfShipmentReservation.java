package com.dji.service.sf;

import com.dji.entity.SfShipment;
import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class SfShipmentReservation {
    private SfShipment shipment;
    private boolean createdNow;
}
