package com.dji.service.sf;

import com.dji.entity.SfShipment;
import com.dji.repository.SfShipmentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class SfShipmentCancellationGuard {
    private final SfShipmentRepository shipmentRepository;

    public void assertNoActiveShipment(Long rentalOrderId) {
        SfShipment active = shipmentRepository.findActiveByOrderIdForUpdate(rentalOrderId);
        if (active != null) {
            throw new IllegalArgumentException(
                    "该订单存在有效顺丰寄件，请先取消或核实寄件后再取消租赁订单");
        }
    }
}
