package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.SfWaybillFeeQuery;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface SfWaybillFeeQueryRepository extends BaseMapper<SfWaybillFeeQuery> {
    String COLUMNS = "id, rental_order_id, waybill_no, environment, sf_order_id, sender_payment_confirmed, status, "
            + "query_count, first_queued_at, last_attempt_at, next_query_at, delivered_observed_at, "
            + "last_response_json, fee_details_json, calculated_amount, error_code, error_message, applied_at, "
            + "create_time, create_user, modify_time, modify_user, delete_status";

    @Select("SELECT " + COLUMNS + " FROM sf_waybill_fee_query WHERE delete_status=0 "
            + "AND rental_order_id=#{orderId} AND waybill_no=#{waybillNo} AND environment=#{environment} LIMIT 1")
    SfWaybillFeeQuery findByOrderWaybillAndEnvironment(@Param("orderId") Long orderId,
                                                        @Param("waybillNo") String waybillNo,
                                                        @Param("environment") String environment);

    @Select("SELECT " + COLUMNS + " FROM sf_waybill_fee_query WHERE delete_status=0 AND id=#{id} FOR UPDATE")
    SfWaybillFeeQuery findByIdForUpdate(@Param("id") Long id);

    @Select("SELECT " + COLUMNS + " FROM sf_waybill_fee_query WHERE delete_status=0 AND rental_order_id=#{orderId} "
            + "ORDER BY create_time DESC, id DESC")
    List<SfWaybillFeeQuery> findByOrderId(@Param("orderId") Long orderId);

    @Select("SELECT " + COLUMNS + " FROM sf_waybill_fee_query WHERE delete_status=0 AND ("
            + "(status IN ('PENDING','RETRY') AND next_query_at IS NOT NULL AND next_query_at<=#{now}) "
            + "OR (status='QUERYING' AND last_attempt_at<=#{staleBefore})) "
            + "ORDER BY next_query_at ASC, id ASC LIMIT #{limit}")
    List<SfWaybillFeeQuery> findDue(@Param("now") LocalDateTime now,
                                    @Param("staleBefore") LocalDateTime staleBefore,
                                    @Param("limit") int limit);

    @Update("UPDATE sf_waybill_fee_query SET status='PENDING', error_code=NULL, error_message=NULL, "
            + "next_query_at=#{now}, modify_time=#{now} WHERE delete_status=0 "
            + "AND status IN ('PERMISSION_DENIED','QUERYING')")
    int requeuePausedAfterPermission(@Param("now") LocalDateTime now);
}
