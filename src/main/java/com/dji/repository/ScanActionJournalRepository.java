package com.dji.repository;
import com.dji.entity.ScanActionJournal;
import org.apache.ibatis.annotations.*;
import org.springframework.stereotype.Repository;
@Repository
public interface ScanActionJournalRepository {
    String COLUMNS="request_id,order_id,equipment_id,actor_id,action,payload_hash,payload_json,status,message,order_status,created_at,updated_at,active_order_id,active_equipment_id";
    @Select("SELECT "+COLUMNS+" FROM scan_action_journal WHERE request_id=#{requestId}")
    ScanActionJournal findByRequestId(@Param("requestId") String requestId);
    @Select("SELECT "+COLUMNS+" FROM scan_action_journal WHERE request_id=#{requestId} FOR UPDATE")
    ScanActionJournal findByRequestIdForUpdate(@Param("requestId") String requestId);
    @Update("UPDATE scan_action_journal SET status='PROCESSING',updated_at=CURRENT_TIMESTAMP WHERE request_id=#{requestId} AND status='UNKNOWN' AND active_order_id=order_id AND active_equipment_id=equipment_id")
    int claimRecovery(@Param("requestId") String requestId);
    @Select("SELECT "+COLUMNS+" FROM scan_action_journal WHERE active_order_id=#{orderId} FOR UPDATE")
    ScanActionJournal findActiveByOrderId(@Param("orderId") Long orderId);
    @Select("SELECT "+COLUMNS+" FROM scan_action_journal WHERE active_equipment_id=#{equipmentId}")
    ScanActionJournal findActiveByEquipmentId(@Param("equipmentId") Long equipmentId);
    @Insert("INSERT INTO scan_action_journal (request_id,order_id,equipment_id,actor_id,action,payload_hash,payload_json,status,message,order_status,created_at,updated_at,active_order_id,active_equipment_id) "
            +"VALUES (#{requestId},#{orderId},#{equipmentId},#{actorId},#{action},#{payloadHash},#{payloadJson},#{status},#{message},#{orderStatus},#{createdAt},#{createdAt},CASE WHEN #{status}='REJECTED' THEN NULL ELSE #{orderId} END,CASE WHEN #{status}='REJECTED' THEN NULL ELSE #{equipmentId} END)")
    int insert(ScanActionJournal journal);
    @Update("UPDATE scan_action_journal SET status='SUCCEEDED', order_status=#{orderStatus}, message=#{message}, active_order_id=NULL,active_equipment_id=NULL,updated_at=CURRENT_TIMESTAMP "
            +"WHERE request_id=#{requestId} AND status='PROCESSING'")
    int succeed(@Param("requestId") String requestId,@Param("orderStatus") String orderStatus,@Param("message") String message);
    @Update("UPDATE scan_action_journal SET status='UNKNOWN',message=#{message},updated_at=CURRENT_TIMESTAMP WHERE request_id=#{requestId} AND status='PROCESSING'")
    int markUnknown(@Param("requestId") String requestId,@Param("message") String message);
}
