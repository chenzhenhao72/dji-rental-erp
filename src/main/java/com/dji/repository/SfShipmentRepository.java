package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.SfShipment;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface SfShipmentRepository extends BaseMapper<SfShipment> {
    String COLUMNS = "id, rental_order_id, sf_order_id, environment, status, request_hash, "
            + "sender_snapshot_json, receiver_snapshot_json, request_payload_json, response_payload_json, "
            + "waybill_no, filter_result, tracking_fill_status, error_code, error_message, pay_method, "
            + "express_type_id, weight_kg, insured_value, pickup_start_time, pickup_end_time, submitted_at, "
            + "resolved_at, cancelled_at, verify_attempts, create_time, create_user, modify_time, modify_user, delete_status";

    @Select("SELECT " + COLUMNS + " FROM sf_shipment WHERE delete_status = 0 AND rental_order_id = #{orderId} "
            + "AND status IN ('RESERVED','SUBMITTING','VERIFYING','CREATED','PENDING_REVIEW','CANCEL_PENDING','CANCEL_UNKNOWN','CANCEL_FAILED','MANUAL_REVIEW') "
            + "ORDER BY id DESC LIMIT 1")
    SfShipment findActiveByOrderId(@Param("orderId") Long orderId);

    @Select("SELECT " + COLUMNS + " FROM sf_shipment WHERE delete_status = 0 AND rental_order_id = #{orderId} "
            + "AND status IN ('RESERVED','SUBMITTING','VERIFYING','CREATED','PENDING_REVIEW','CANCEL_PENDING','CANCEL_UNKNOWN','CANCEL_FAILED','MANUAL_REVIEW') "
            + "ORDER BY id DESC LIMIT 1 FOR UPDATE")
    SfShipment findActiveByOrderIdForUpdate(@Param("orderId") Long orderId);

    @Select("SELECT " + COLUMNS + " FROM sf_shipment WHERE delete_status = 0 AND id = #{id} FOR UPDATE")
    SfShipment findByIdForUpdate(@Param("id") Long id);

    @Select("SELECT " + COLUMNS + " FROM sf_shipment WHERE delete_status = 0 AND rental_order_id = #{orderId} ORDER BY create_time DESC, id DESC")
    List<SfShipment> findByOrderId(@Param("orderId") Long orderId);

    @Select("SELECT " + COLUMNS + " FROM sf_shipment WHERE delete_status = 0 "
            + "AND (status IN ('RESERVED','SUBMITTING','VERIFYING','PENDING_REVIEW','CANCEL_PENDING','CANCEL_UNKNOWN') "
            + "OR (status='CREATED' AND tracking_fill_status IN ('PENDING','CONFLICT'))) "
            + "ORDER BY modify_time ASC LIMIT #{limit}")
    List<SfShipment> findReconcileCandidates(@Param("limit") int limit);
}
