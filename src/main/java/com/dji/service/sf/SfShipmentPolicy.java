package com.dji.service.sf;

import com.dji.entity.RentalOrder;
import com.dji.entity.SfShipment;

public final class SfShipmentPolicy {
    private SfShipmentPolicy() {}

    public static SfShipment validateCreate(RentalOrder order, SfShipment activeShipment) {
        if (order == null) throw new IllegalArgumentException("租赁订单不存在");
        if (!"CONFIRMED".equals(order.getStatus())) {
            throw new IllegalArgumentException("只有已确认订单可以创建顺丰寄件");
        }
        if (activeShipment != null) return activeShipment;
        if (hasText(order.getTrackingNoSend())) {
            throw new IllegalArgumentException("订单已有寄件单号，请先核实或清除后再下单");
        }
        return null;
    }

    public static void validateCancel(RentalOrder order, SfShipment shipment) {
        if (shipment == null || !isCancellable(shipment.getStatus())) {
            throw new IllegalArgumentException("该顺丰寄件当前不可取消");
        }
        if (!"CONFIRMED".equals(order.getStatus())) {
            throw new IllegalArgumentException("订单已确认发货，不能从系统取消顺丰寄件");
        }
        if (!hasText(shipment.getWaybillNo())) {
            throw new IllegalArgumentException("顺丰运单号尚未生成，请等待结果核实");
        }
        if (!shipment.getWaybillNo().equals(trim(order.getTrackingNoSend()))) {
            throw new IllegalArgumentException("订单当前单号与顺丰寄件记录不一致");
        }
    }

    public static boolean isActive(String status) {
        return "RESERVED".equals(status) || "SUBMITTING".equals(status)
                || "VERIFYING".equals(status) || "CREATED".equals(status)
                || "PENDING_REVIEW".equals(status) || "CANCEL_PENDING".equals(status)
                || "CANCEL_UNKNOWN".equals(status) || "CANCEL_FAILED".equals(status)
                || "MANUAL_REVIEW".equals(status);
    }

    private static boolean isCancellable(String status) {
        return "CREATED".equals(status) || "PENDING_REVIEW".equals(status)
                || "CANCEL_FAILED".equals(status);
    }

    private static boolean hasText(String value) { return value != null && !value.trim().isEmpty(); }
    private static String trim(String value) { return value == null ? null : value.trim(); }
}
