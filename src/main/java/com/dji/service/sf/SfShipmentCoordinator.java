package com.dji.service.sf;

import com.dji.common.dto.sf.SfShipmentCreateDTO;
import com.dji.entity.SfShipment;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class SfShipmentCoordinator {
    private final SfShipmentPersistenceService persistence;
    private final SfShipmentApiClient client;

    @Value("${sf.shipment-enabled:false}") private boolean shipmentEnabled;
    @Value("${sf.shipment-sandbox:false}") private boolean sandbox;

    public SfShipment create(Long orderId, SfShipmentCreateDTO request) {
        requireEnabled();
        SfShipmentReservation reservation;
        try {
            reservation = persistence.reserve(orderId, request, sandbox);
        } catch (DataIntegrityViolationException race) {
            SfShipment winner = persistence.findActiveAccessible(orderId);
            if (winner != null) return winner;
            throw race;
        }
        if (!reservation.isCreatedNow()) return reservation.getShipment();
        SfShipment submitting = persistence.markSubmitting(reservation.getShipment().getId());
        try {
            SfShipment result = persistence.finishCreate(submitting.getId(), client.create(submitting, sandbox));
            if ("CREATE_FAILED".equals(result.getStatus())) {
                throw new IllegalArgumentException(message(result, "顺丰下单失败"));
            }
            return result;
        } catch (SfApiTransportException e) {
            persistence.markCreateUnknown(submitting.getId(), "顺丰下单结果待核实");
            throw e;
        }
    }

    public SfShipment cancel(Long orderId, Long shipmentId) {
        SfShipmentCancelReservation reservation = persistence.startCancel(orderId, shipmentId);
        SfShipment pending = reservation.getShipment();
        if (!reservation.isCallRemoteNow()) return pending;
        try {
            SfShipment result = persistence.finishCancel(pending.getId(), client.cancel(pending, sandbox));
            if ("CANCEL_FAILED".equals(result.getStatus())) {
                throw new IllegalArgumentException(message(result, "顺丰取消失败"));
            }
            return result;
        } catch (SfApiTransportException e) {
            persistence.markCancelUnknown(pending.getId(), "顺丰取消结果待核实");
            throw e;
        }
    }

    public boolean isShipmentEnabled() { return shipmentEnabled; }
    public boolean isSandbox() { return sandbox; }

    private void requireEnabled() {
        if (!shipmentEnabled) throw new IllegalStateException("顺丰寄件功能尚未启用");
    }

    private static String message(SfShipment shipment, String fallback) {
        String value = shipment.getErrorMessage();
        return value == null || value.trim().isEmpty() ? fallback : value;
    }
}
