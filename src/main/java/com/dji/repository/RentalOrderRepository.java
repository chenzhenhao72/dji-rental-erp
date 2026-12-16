package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.RentalOrder;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;

@Repository
public interface RentalOrderRepository extends BaseMapper<RentalOrder> {

    /** Benefits retain financial review history after the main order is soft-deleted. */
    @Select("SELECT * FROM rental_order WHERE id=#{id}")
    RentalOrder findAnyByIdForBenefit(@Param("id") Long id);
    @Select("SELECT * FROM rental_order WHERE id=#{id} FOR UPDATE")
    RentalOrder lockAnyByIdForBenefit(@Param("id") Long id);

    /** Cursor batch used by the hourly scanner so every future order is evaluated without one large query. */
    @Select("SELECT id, order_no, equipment_id, equipment_sn, equipment_name, start_date, end_date, "
            + "send_estimate_days, return_estimate_days, pickup_method, status, send_time, tracking_no_send, "
            + "create_user, modify_time, delete_status FROM rental_order WHERE delete_status=0 "
            + "AND status='CONFIRMED' AND send_time IS NULL AND end_date>=#{today} AND id>#{afterId} "
            + "ORDER BY id LIMIT #{limit}")
    List<RentalOrder> findScheduleOptimizationCandidateBatch(@Param("today") java.time.LocalDate today,
                                                              @Param("afterId") long afterId,
                                                              @Param("limit") int limit);

    @Select("SELECT id, order_no, equipment_id, equipment_sn, equipment_name, cover_image_url, source_shop_name, xianyu_buyer_nick, customer_name, user_nickname, customer_mobile, customer_id_card, customer_address, start_date, end_date, rental_days, send_cost, total_rental_fee, accessory_fee, deposit_type, deposit_amount, deposit_status, niuniu_deposit_no, niuniu_account_id, niuniu_account_name, niuniu_snapshot_id, logistics_company_id, logistics_company_name, tracking_no_send, tracking_no_return, send_time, return_time, send_estimate_days, return_estimate_days, pickup_method, status, cancelled_at, direct_ship_to_order_id, direct_ship_at, remark, benefit_record_id, benefit_order_no, benefit_income, benefit_platform_fee, benefit_review_status, benefit_income_user_id, benefit_fee_user_id, order_profit, niuniu_cost, cash_cost, send_voucher, receive_voucher, extra_files, platform_id, platform_name, platform_merchant_id, platform_merchant_name, platform_fee_rate, deposit_platform_id, deposit_platform_name, deposit_platform_merchant_id, deposit_platform_merchant_name, deposit_fee_rate, deposit_fixed_fee, income_user_id, express_user_id, software_fee_user_id, deposit_fee_user_id, promoter_id, promoter_name, promoter_markup_rate, promoter_commission_rate, promoter_commission, promoter_commission_user_id, history_source_site, history_source_table, history_source_id, history_import_batch_id, history_source_hash, create_time, create_user, modify_time, modify_user, delete_status FROM rental_order WHERE delete_status = 0 AND id = #{id}")
    RentalOrder findById(@Param("id") Long id);

    @Select("SELECT id, order_no, equipment_id, equipment_sn, equipment_name, cover_image_url, source_shop_name, xianyu_buyer_nick, customer_name, user_nickname, customer_mobile, customer_id_card, customer_address, start_date, end_date, rental_days, send_cost, total_rental_fee, accessory_fee, deposit_type, deposit_amount, deposit_status, niuniu_deposit_no, niuniu_account_id, niuniu_account_name, niuniu_snapshot_id, logistics_company_id, logistics_company_name, tracking_no_send, tracking_no_return, send_time, return_time, send_estimate_days, return_estimate_days, pickup_method, status, cancelled_at, direct_ship_to_order_id, direct_ship_at, remark, benefit_record_id, benefit_order_no, benefit_income, benefit_platform_fee, benefit_review_status, benefit_income_user_id, benefit_fee_user_id, order_profit, niuniu_cost, cash_cost, send_voucher, receive_voucher, extra_files, platform_id, platform_name, platform_merchant_id, platform_merchant_name, platform_fee_rate, deposit_platform_id, deposit_platform_name, deposit_platform_merchant_id, deposit_platform_merchant_name, deposit_fee_rate, deposit_fixed_fee, income_user_id, express_user_id, software_fee_user_id, deposit_fee_user_id, promoter_id, promoter_name, promoter_markup_rate, promoter_commission_rate, promoter_commission, promoter_commission_user_id, history_source_site, history_source_table, history_source_id, history_import_batch_id, history_source_hash, create_time, create_user, modify_time, modify_user, delete_status FROM rental_order WHERE delete_status = 0 AND id = #{id} FOR UPDATE")
    RentalOrder findByIdForUpdate(@Param("id") Long id);

    @Select("SELECT id, order_no, tracking_no_send, status, send_cost, order_profit, history_source_site, delete_status "
            + "FROM rental_order WHERE delete_status=0 AND UPPER(TRIM(tracking_no_send))=#{waybillNo} ORDER BY id ASC")
    List<RentalOrder> findActiveByExactTrackingNoSend(@Param("waybillNo") String waybillNo);



    @Select("SELECT id, order_no, equipment_id, equipment_sn, equipment_name, cover_image_url, source_shop_name, xianyu_buyer_nick, customer_name, user_nickname, customer_mobile, customer_id_card, customer_address, start_date, end_date, rental_days, send_cost, total_rental_fee, accessory_fee, deposit_type, deposit_amount, deposit_status, niuniu_deposit_no, niuniu_account_id, niuniu_account_name, niuniu_snapshot_id, logistics_company_id, logistics_company_name, tracking_no_send, tracking_no_return, send_time, return_time, send_estimate_days, return_estimate_days, pickup_method, status, direct_ship_to_order_id, direct_ship_at, remark, benefit_record_id, benefit_order_no, benefit_income, benefit_platform_fee, benefit_review_status, benefit_income_user_id, benefit_fee_user_id, order_profit, niuniu_cost, cash_cost, send_voucher, receive_voucher, extra_files, platform_id, platform_name, platform_merchant_id, platform_merchant_name, platform_fee_rate, deposit_platform_id, deposit_platform_name, deposit_platform_merchant_id, deposit_platform_merchant_name, deposit_fee_rate, deposit_fixed_fee, income_user_id, express_user_id, software_fee_user_id, deposit_fee_user_id, promoter_id, promoter_name, promoter_markup_rate, promoter_commission_rate, promoter_commission, promoter_commission_user_id, history_source_site, history_source_table, history_source_id, history_import_batch_id, history_source_hash, create_time, create_user, modify_time, modify_user, delete_status FROM rental_order WHERE delete_status = 0 AND order_no = #{orderNo}")
    RentalOrder findByOrderNo(@Param("orderNo") String orderNo);

    /**
     * 仅有效订单参与订单号唯一性判断。已逻辑删除的历史订单可以保留同号记录，
     * 数据库由 active_order_no 生成列上的唯一索引作最终并发保障。
     */
    @Select("SELECT id, order_no, delete_status FROM rental_order WHERE delete_status = 0 AND order_no = #{orderNo} LIMIT 1")
    RentalOrder findActiveByOrderNo(@Param("orderNo") String orderNo);

    @Select("SELECT id, order_no, idempotency_key, idempotency_payload_hash, equipment_id, equipment_sn, equipment_name, customer_name, user_nickname, customer_mobile, start_date, end_date, rental_days, send_cost, total_rental_fee, accessory_fee, deposit_type, deposit_amount, send_estimate_days, return_estimate_days, pickup_method, promoter_id, promoter_name, promoter_markup_rate, promoter_commission_rate, promoter_commission, status, create_time, delete_status FROM rental_order WHERE delete_status = 0 AND idempotency_key = #{key} LIMIT 1")
    RentalOrder findByIdempotencyKey(@Param("key") String key);

    @Select("SELECT id, order_no, equipment_name, niuniu_deposit_no FROM rental_order WHERE delete_status = 0 AND niuniu_deposit_no = #{niuniuDepositNo} LIMIT 1")
    RentalOrder findByNiuniuDepositNo(@Param("niuniuDepositNo") String niuniuDepositNo);

    /**
     * 自动绑机锁内重查使用。FOR UPDATE 强制当前读，避免复用事务早期的一致性快照。
     */
    @Select("SELECT id, order_no, equipment_id, start_date, end_date, send_estimate_days, return_estimate_days, pickup_method, status, send_time, direct_ship_to_order_id, direct_ship_at, delete_status "
            + "FROM rental_order WHERE delete_status = 0 AND equipment_id = #{equipmentId} "
            + "AND (status IN ('CONFIRMED','SHIPPED','DELIVERED','RETURNING','SENT') "
            + "OR direct_ship_to_order_id IS NOT NULL "
            + "OR id IN (SELECT direct_source.direct_ship_to_order_id FROM rental_order direct_source "
            + "WHERE direct_source.delete_status = 0 AND direct_source.equipment_id = #{equipmentId} "
            + "AND direct_source.direct_ship_to_order_id IS NOT NULL)) ORDER BY id FOR UPDATE")
    List<RentalOrder> findSchedulingOrdersForUpdate(@Param("equipmentId") Long equipmentId);

    /**
     * 按租赁开始月份查询订单（用于分账统计，排除已取消）。
     * 改用 start_date 而非 create_time，确保按业务时间统计。
     */
    @Select("<script>" +
            "SELECT id, order_no, equipment_id, equipment_sn, equipment_name, cover_image_url, source_shop_name, xianyu_buyer_nick, customer_name, user_nickname, customer_mobile, customer_id_card, customer_address, start_date, end_date, rental_days, send_cost, total_rental_fee, accessory_fee, deposit_type, deposit_amount, deposit_status, niuniu_deposit_no, niuniu_account_id, niuniu_account_name, niuniu_snapshot_id, logistics_company_id, logistics_company_name, tracking_no_send, tracking_no_return, send_time, return_time, send_estimate_days, return_estimate_days, pickup_method, status, remark, benefit_record_id, benefit_order_no, benefit_income, benefit_platform_fee, benefit_review_status, benefit_income_user_id, benefit_fee_user_id, order_profit, niuniu_cost, cash_cost, send_voucher, receive_voucher, extra_files, platform_id, platform_name, platform_merchant_id, platform_merchant_name, platform_fee_rate, deposit_platform_id, deposit_platform_name, deposit_platform_merchant_id, deposit_platform_merchant_name, deposit_fee_rate, deposit_fixed_fee, income_user_id, express_user_id, software_fee_user_id, deposit_fee_user_id, promoter_id, promoter_name, promoter_markup_rate, promoter_commission_rate, promoter_commission, promoter_commission_user_id, history_source_site, create_time, create_user, modify_time, modify_user, delete_status FROM rental_order WHERE delete_status = 0 " +
            "AND DATE_FORMAT(start_date, '%Y-%m') = #{month} " +
            "AND status != 'CANCELLED' " +
            "ORDER BY start_date DESC " +
            "</script>")
    List<RentalOrder> findByCreateMonth(@Param("month") String month);

    /**
     * 查询所有有订单的月份（去重）
     */
    @Select("SELECT DISTINCT DATE_FORMAT(start_date, '%Y-%m') AS month FROM rental_order WHERE delete_status = 0 AND status != 'CANCELLED' AND start_date IS NOT NULL ORDER BY month DESC")
    List<String> findDistinctMonths();

    /**
     * 查询某月份已完成订单数
     */
    @Select("SELECT COUNT(*) FROM rental_order WHERE delete_status = 0 AND DATE_FORMAT(start_date, '%Y-%m') = #{month} AND status = 'COMPLETED'")
    int countCompletedByMonth(@Param("month") String month);

    /**
     * 查询某月份总订单数
     */
    @Select("SELECT COUNT(*) FROM rental_order WHERE delete_status = 0 AND DATE_FORMAT(start_date, '%Y-%m') = #{month} AND status != 'CANCELLED'")
    int countTotalByMonth(@Param("month") String month);

    /**
     * 推广员月度佣金汇总
     */
    @Select("SELECT DATE_FORMAT(start_date, '%Y-%m') AS month, COUNT(*) AS order_count, SUM(promoter_commission) AS total_commission FROM rental_order WHERE delete_status = 0 AND promoter_id = #{promoterId} AND status != 'CANCELLED' AND promoter_commission IS NOT NULL AND history_source_site IS NULL GROUP BY month ORDER BY month DESC")
    List<Map<String, Object>> selectMonthlyCommissionByPromoterId(@Param("promoterId") Long promoterId);

    /**
     * 锁定一批达到清理期限的取消单。锁内重新判断 delete_status，支持多实例并发执行。
     */
    @Select("SELECT id, order_no, equipment_sn, equipment_name, customer_name, start_date, end_date, rental_days, " +
            "create_user, cancelled_at, direct_ship_to_order_id, direct_ship_at, modify_time, create_time, status, delete_status " +
            "FROM rental_order WHERE delete_status = 0 AND status = 'CANCELLED' " +
            "AND COALESCE(cancelled_at, direct_ship_to_order_id, direct_ship_at, modify_time, create_time) <= #{cutoff} " +
            // 历史完结单纠错保留；即使审计被软删除也仍是保留依据。旧日志非 JSON 时安全跳过。
            "AND NOT EXISTS (SELECT 1 FROM audit_log a WHERE a.module = '租赁订单' AND a.action = '取消' " +
            "AND JSON_UNQUOTE(JSON_EXTRACT(IF(JSON_VALID(a.detail), a.detail, '{}'), '$.orderId')) = CAST(rental_order.id AS CHAR) " +
            "AND JSON_UNQUOTE(JSON_EXTRACT(IF(JSON_VALID(a.detail), a.detail, '{}'), '$.fromStatus')) = 'COMPLETED' " +
            "AND JSON_UNQUOTE(JSON_EXTRACT(IF(JSON_VALID(a.detail), a.detail, '{}'), '$.toStatus')) = 'CANCELLED') " +
            "ORDER BY COALESCE(cancelled_at, direct_ship_to_order_id, direct_ship_at, modify_time, create_time), id LIMIT #{limit} FOR UPDATE")
    List<RentalOrder> findCancelledOrdersForCleanup(@Param("cutoff") java.time.LocalDateTime cutoff,
                                                    @Param("limit") int limit);

    /** 只查询本系统创建、寄付且带顺丰订单身份的费用候选；App手工单走账单导入。 */
    @Select("SELECT DISTINCT o.id, o.order_no, o.logistics_company_id, o.logistics_company_name, o.tracking_no_send, o.status, "
            + "o.send_cost, o.order_profit, o.send_time, o.create_time, o.modify_time, o.delete_status "
            + "FROM rental_order o JOIN sf_shipment s ON s.rental_order_id=o.id "
            + "WHERE o.delete_status=0 AND o.status='SHIPPED' AND o.send_cost=0 AND o.tracking_no_send IS NOT NULL "
            + "AND s.delete_status=0 AND s.environment='PROD' AND s.sf_order_id IS NOT NULL AND TRIM(s.sf_order_id)<>'' "
            + "AND s.pay_method=1 AND s.waybill_no=o.tracking_no_send "
            + "ORDER BY o.send_time ASC, o.id ASC")
    List<RentalOrder> findSfZeroCostShippedOrders();
}
