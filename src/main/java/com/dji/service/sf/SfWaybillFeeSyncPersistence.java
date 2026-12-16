package com.dji.service.sf;

import com.dji.entity.RentalOrder;
import com.dji.entity.SfFeeSyncChange;
import com.dji.entity.SfFeeSyncControl;
import com.dji.entity.SfFeeSyncRun;
import com.dji.entity.SfShipment;
import com.dji.entity.SfWaybillFeeQuery;
import com.dji.entity.LogisticsBillItem;
import com.dji.repository.RentalOrderRepository;
import com.dji.repository.SfFeeSyncChangeRepository;
import com.dji.repository.SfFeeSyncControlRepository;
import com.dji.repository.SfFeeSyncRunRepository;
import com.dji.repository.SfShipmentRepository;
import com.dji.repository.SfWaybillFeeQueryRepository;
import com.dji.repository.LogisticsBillItemRepository;
import com.dji.security.DataScope;
import com.dji.security.SecurityUtils;
import com.dji.service.AuditLogService;
import com.dji.service.RentalOrderService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.beans.factory.annotation.Autowired;
import com.dji.service.logisticsbill.LogisticsBillParser;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.nio.charset.StandardCharsets;

/** 费用任务的数据库短事务：永远不在事务内调用顺丰。 */
@Service
@RequiredArgsConstructor
public class SfWaybillFeeSyncPersistence {
    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private final RentalOrderRepository orderRepository;
    private final SfWaybillFeeQueryRepository queryRepository;
    private final SfFeeSyncRunRepository runRepository;
    private final SfFeeSyncChangeRepository changeRepository;
    private final SfFeeSyncControlRepository controlRepository;
    private final SfShipmentRepository shipmentRepository;
    private final RentalOrderService rentalOrderService;
    private final AuditLogService auditLogService;
    private final ObjectMapper objectMapper;
    /** 可选字段注入保持既有构造型单测兼容；生产容器始终提供统一账单仓库。 */
    @Autowired(required = false)
    private LogisticsBillItemRepository billItemRepository;

    @Transactional
    public String startRun() {
        SfFeeSyncRun run = new SfFeeSyncRun();
        run.setRunId(UUID.randomUUID().toString());
        run.setStatus("RUNNING");
        run.setScannedCount(0);
        run.setQueriedCount(0);
        run.setAppliedCount(0);
        run.setRetryCount(0);
        run.setManualReviewCount(0);
        run.setSkippedCount(0);
        run.setPermissionDeniedCount(0);
        run.setStartedAt(LocalDateTime.now());
        run.setDeleteStatus(false);
        runRepository.insert(run);
        return run.getRunId();
    }

    /** 发现仅在途顺丰零成本订单，并在本事务中认领最多 limit 条到 QUERYING。 */
    @Transactional
    public List<SfWaybillFeeQuery> discoverAndClaimDue(int limit) {
        LocalDateTime now = LocalDateTime.now();
        for (RentalOrder order : orderRepository.findSfZeroCostShippedOrders()) {
            queueIfAbsent(order, now);
        }
        List<SfWaybillFeeQuery> claimed = new ArrayList<>();
        for (SfWaybillFeeQuery preview : queryRepository.findDue(now, now.minusMinutes(35), limit)) {
            SfWaybillFeeQuery query = queryRepository.findByIdForUpdate(preview.getId());
            if (query == null || !isDue(query, now)) continue;
            if (stopBeforeRemoteQueryIfNeeded(query, now)) continue;
            query.setStatus("QUERYING");
            query.setQueryCount((query.getQueryCount() == null ? 0 : query.getQueryCount()) + 1);
            query.setLastAttemptAt(now);
            queryRepository.updateById(query);
            claimed.add(query);
        }
        return claimed;
    }

    @Transactional
    public SfWaybillFeeAttemptResult finishAttempt(String runId, Long queryId, SfWaybillFeeResult result) {
        SfWaybillFeeQuery query = queryRepository.findByIdForUpdate(queryId);
        if (query == null) return SfWaybillFeeAttemptResult.SKIPPED;
        LocalDateTime now = LocalDateTime.now();
        query.setLastResponseJson(safeJson(result.getRawResponse()));
        query.setFeeDetailsJson(safeJson(result.getFeeDetailsJson()));
        query.setCalculatedAmount(result.getAmount());
        query.setErrorCode(limit(result.getErrorCode(), 50));
        query.setErrorMessage(limit(result.getErrorMessage(), 500));

        if (result.getOutcome() == SfWaybillFeeResult.Outcome.PERMISSION_DENIED) {
            openPermissionCircuit(result);
            query.setStatus("PERMISSION_DENIED");
            query.setNextQueryAt(null);
            queryRepository.updateById(query);
            return SfWaybillFeeAttemptResult.PERMISSION_DENIED;
        }
        RentalOrder order = orderRepository.findByIdForUpdate(query.getRentalOrderId());
        if (result.getOutcome() == SfWaybillFeeResult.Outcome.RETRY) {
            return scheduleRetryOrManual(query, order, now);
        }
        if (result.getOutcome() == SfWaybillFeeResult.Outcome.MANUAL_REVIEW) {
            query.setStatus("MANUAL_REVIEW");
            query.setNextQueryAt(null);
            queryRepository.updateById(query);
            return SfWaybillFeeAttemptResult.MANUAL_REVIEW;
        }
        return applyValidatedAmount(runId, query, order, result, now);
    }

    public boolean isPermissionCircuitOpen() {
        SfFeeSyncControl control = controlRepository.findByControlKey("WAYBILL_FEE");
        return control != null && Boolean.TRUE.equals(control.getPermissionCircuitOpen());
    }

    @Transactional
    public void resumePermissionCircuit() {
        SfFeeSyncControl control = controlRepository.findByControlKeyForUpdate("WAYBILL_FEE");
        if (control == null) {
            control = new SfFeeSyncControl();
            control.setControlKey("WAYBILL_FEE");
            control.setPermissionCircuitOpen(false);
            control.setDeleteStatus(false);
            controlRepository.insert(control);
        } else {
            control.setPermissionCircuitOpen(false);
            control.setLastErrorCode(null);
            control.setLastErrorMessage(null);
            controlRepository.updateById(control);
        }
        queryRepository.requeuePausedAfterPermission(LocalDateTime.now());
    }

    @Transactional
    public void finishRun(String runId, String status, SfWaybillFeeSyncReport report) {
        SfFeeSyncRun run = runRepository.findByRunIdForUpdate(runId);
        if (run == null) return;
        run.setStatus(status);
        run.setScannedCount(report.getScanned());
        run.setQueriedCount(report.getQueried());
        run.setAppliedCount(report.getApplied());
        run.setRetryCount(report.getRetry());
        run.setManualReviewCount(report.getManualReview());
        run.setSkippedCount(report.getSkipped());
        run.setPermissionDeniedCount(report.getPermissionDenied());
        run.setErrorMessage("PERMISSION_DENIED".equals(status) ? "A1004: 顺丰费用查询接口未开通" : null);
        run.setFinishedAt(LocalDateTime.now());
        runRepository.updateById(run);
    }

    public List<SfWaybillFeeQuery> listAccessible(Long orderId) {
        requireAccessibleOrder(orderId);
        return queryRepository.findByOrderId(orderId);
    }

    @Transactional
    public int retryAccessible(Long orderId) {
        RentalOrder order = orderRepository.findByIdForUpdate(orderId);
        requireAccessible(order);
        if (!"SHIPPED".equals(order.getStatus()) && !"DELIVERED".equals(order.getStatus())) {
            throw new IllegalArgumentException("当前订单状态不支持重试顺丰费用查询");
        }
        if (!isZero(order.getSendCost())) throw new IllegalArgumentException("寄件成本已由人工或自动补齐，不能重试");
        int updated = 0;
        for (SfWaybillFeeQuery preview : queryRepository.findByOrderId(orderId)) {
            SfWaybillFeeQuery query = queryRepository.findByIdForUpdate(preview.getId());
            if (query == null || "APPLIED".equals(query.getStatus()) || "ROLLED_BACK".equals(query.getStatus())) continue;
            query.setStatus("PENDING");
            query.setErrorCode(null);
            query.setErrorMessage(null);
            query.setNextQueryAt(LocalDateTime.now());
            queryRepository.updateById(query);
            updated++;
        }
        return updated;
    }

    /** 只恢复仍完全保持自动回填后镜像的记录，避免覆盖后续人工改动。 */
    @Transactional
    public int rollbackRun(String runId) {
        SfFeeSyncRun run = runRepository.findByRunIdForUpdate(runId);
        if (run == null) throw new IllegalArgumentException("顺丰费用补齐批次不存在");
        if (!"COMPLETED".equals(run.getStatus())) throw new IllegalArgumentException("仅已完成批次可回滚");
        int restored = 0;
        for (SfFeeSyncChange change : changeRepository.findUnrestoredByRunIdForUpdate(runId)) {
            RentalOrder order = orderRepository.findByIdForUpdate(change.getRentalOrderId());
            if (order == null || !sameMoney(order.getSendCost(), change.getAfterSendCost())
                    || !sameMoney(order.getOrderProfit(), change.getAfterOrderProfit())) continue;
            order.setSendCost(change.getBeforeSendCost());
            order.setOrderProfit(change.getBeforeOrderProfit());
            orderRepository.updateById(order);
            change.setRestoredAt(LocalDateTime.now());
            changeRepository.updateById(change);
            SfWaybillFeeQuery query = queryRepository.findByIdForUpdate(change.getFeeQueryId());
            if (query != null && "APPLIED".equals(query.getStatus())) {
                query.setStatus("ROLLED_BACK");
                query.setAppliedAt(null);
                queryRepository.updateById(query);
            }
            if (billItemRepository != null && change.getBillItemId() != null) {
                LogisticsBillItem bill = billItemRepository.findByIdForUpdate(change.getBillItemId());
                if (bill != null && "APPLIED".equals(bill.getStatus())) {
                    bill.setStatus("ROLLED_BACK");
                    bill.setRolledBackAt(LocalDateTime.now());
                    billItemRepository.updateById(bill);
                }
            }
            restored++;
        }
        run.setStatus("ROLLED_BACK");
        run.setFinishedAt(LocalDateTime.now());
        runRepository.updateById(run);
        auditLogService.recordSystem("顺丰费用补齐", "回滚", "批次 " + runId,
                "{\"restoredCount\":" + restored + "}");
        return restored;
    }

    private void openPermissionCircuit(SfWaybillFeeResult result) {
        SfFeeSyncControl control = controlRepository.findByControlKeyForUpdate("WAYBILL_FEE");
        if (control == null) {
            control = new SfFeeSyncControl();
            control.setControlKey("WAYBILL_FEE");
            control.setDeleteStatus(false);
            controlRepository.insert(control);
        }
        control.setPermissionCircuitOpen(true);
        control.setLastErrorCode(limit(result.getErrorCode(), 50));
        control.setLastErrorMessage(limit(result.getErrorMessage(), 500));
        controlRepository.updateById(control);
    }

    /** 认领后、调用远端前再次锁订单，终态或人工已改动时不产生任何顺丰请求。 */
    private boolean stopBeforeRemoteQueryIfNeeded(SfWaybillFeeQuery query, LocalDateTime now) {
        RentalOrder order = orderRepository.findByIdForUpdate(query.getRentalOrderId());
        String invalid = validateCurrentOrder(query, order, now);
        if (invalid == null && query.getFirstQueuedAt() != null && query.getFirstQueuedAt().plusDays(30).isBefore(now)) {
            invalid = "STALE_30_DAYS";
        }
        if (invalid == null) return false;
        boolean manual = "ORDER_TERMINAL".equals(invalid) || "DELIVERED_EXPIRED".equals(invalid)
                || "STALE_30_DAYS".equals(invalid);
        query.setStatus(manual ? "MANUAL_REVIEW" : "SKIPPED");
        query.setErrorCode(invalid);
        query.setErrorMessage("STALE_30_DAYS".equals(invalid)
                ? "顺丰费用超过30天仍未确认，请人工核对" : orderMessage(invalid));
        query.setNextQueryAt(null);
        queryRepository.updateById(query);
        return true;
    }

    private SfWaybillFeeAttemptResult applyValidatedAmount(String runId, SfWaybillFeeQuery query, RentalOrder order,
                                                            SfWaybillFeeResult result, LocalDateTime now) {
        String invalid = validateCurrentOrder(query, order, now);
        if (invalid != null) {
            query.setStatus("ORDER_TERMINAL".equals(invalid) ? "MANUAL_REVIEW" : "SKIPPED");
            query.setErrorCode(invalid);
            query.setErrorMessage(orderMessage(invalid));
            query.setNextQueryAt(null);
            queryRepository.updateById(query);
            return "ORDER_TERMINAL".equals(invalid) ? SfWaybillFeeAttemptResult.MANUAL_REVIEW
                    : SfWaybillFeeAttemptResult.SKIPPED;
        }
        BigDecimal beforeCost = order.getSendCost();
        BigDecimal beforeProfit = order.getOrderProfit();
        order.setSendCost(result.getAmount());
        rentalOrderService.calcAndFillProfit(order);
        orderRepository.updateById(order);

        query.setStatus("APPLIED");
        query.setAppliedAt(now);
        query.setNextQueryAt(null);
        query.setErrorCode(null);
        query.setErrorMessage(null);
        queryRepository.updateById(query);

        SfFeeSyncChange change = new SfFeeSyncChange();
        change.setRunId(runId);
        change.setRentalOrderId(order.getId());
        change.setFeeQueryId(query.getId());
        change.setSourceType("API_QUERY");
        change.setSourceRecordId(query.getId());
        change.setBeforeSendCost(beforeCost);
        change.setBeforeOrderProfit(beforeProfit);
        change.setAfterSendCost(order.getSendCost());
        change.setAfterOrderProfit(order.getOrderProfit());
        change.setDeleteStatus(false);
        LogisticsBillItem billItem = mirrorApiBill(query, order, result, beforeCost, beforeProfit, now);
        if (billItem != null) change.setBillItemId(billItem.getId());
        changeRepository.insert(change);
        auditLogService.recordSystem("顺丰费用补齐", "回填寄件成本", "订单 " + order.getOrderNo(),
                "{\"runId\":\"" + runId + "\",\"queryId\":" + query.getId()
                        + ",\"beforeSendCost\":\"" + beforeCost + "\",\"afterSendCost\":\""
                        + order.getSendCost() + "\"}");
        return SfWaybillFeeAttemptResult.APPLIED;
    }

    private SfWaybillFeeAttemptResult scheduleRetryOrManual(SfWaybillFeeQuery query, RentalOrder order,
                                                             LocalDateTime now) {
        if (order == null || Boolean.TRUE.equals(order.getDeleteStatus()) || "COMPLETED".equals(order.getStatus())
                || "CANCELLED".equals(order.getStatus())) {
            query.setStatus("MANUAL_REVIEW");
            query.setErrorCode("ORDER_TERMINAL");
            query.setErrorMessage("订单已完结、取消或删除，停止自动回填");
            query.setNextQueryAt(null);
            queryRepository.updateById(query);
            return SfWaybillFeeAttemptResult.MANUAL_REVIEW;
        }
        if (query.getFirstQueuedAt() == null) query.setFirstQueuedAt(now);
        if (query.getFirstQueuedAt().plusDays(30).isBefore(now) || deliveredExpired(query, order, now)) {
            query.setStatus("MANUAL_REVIEW");
            query.setErrorCode(query.getFirstQueuedAt().plusDays(30).isBefore(now) ? "STALE_30_DAYS" : "DELIVERED_EXPIRED");
            query.setErrorMessage("顺丰费用长期未出账，请人工核对");
            query.setNextQueryAt(null);
            queryRepository.updateById(query);
            return SfWaybillFeeAttemptResult.MANUAL_REVIEW;
        }
        query.setStatus("RETRY");
        query.setNextQueryAt(now.plusHours(1));
        queryRepository.updateById(query);
        return SfWaybillFeeAttemptResult.RETRY;
    }

    private void queueIfAbsent(RentalOrder order, LocalDateTime now) {
        String environment = "PROD";
        SfShipment shipment = matchingShipment(order.getId(), order.getTrackingNoSend());
        if (shipment == null || !hasText(shipment.getSfOrderId()) || !Integer.valueOf(1).equals(shipment.getPayMethod())) return;
        if (shipment != null && hasText(shipment.getEnvironment())) environment = shipment.getEnvironment();
        SfWaybillFeeQuery query = queryRepository.findByOrderWaybillAndEnvironment(order.getId(), order.getTrackingNoSend(), environment);
        if (query == null) {
            query = new SfWaybillFeeQuery();
            query.setRentalOrderId(order.getId());
            query.setWaybillNo(order.getTrackingNoSend().trim());
            query.setEnvironment(environment);
            query.setStatus("PENDING");
            query.setQueryCount(0);
            query.setFirstQueuedAt(now);
            query.setNextQueryAt(now);
            query.setDeleteStatus(false);
        }
        if (shipment != null) {
            query.setSfOrderId(shipment.getSfOrderId());
            query.setSenderPaymentConfirmed(Integer.valueOf(1).equals(shipment.getPayMethod()));
        }
        if (query.getId() == null) queryRepository.insert(query);
        else if ("PENDING".equals(query.getStatus()) || "RETRY".equals(query.getStatus())) queryRepository.updateById(query);
    }

    private LogisticsBillItem mirrorApiBill(SfWaybillFeeQuery query, RentalOrder order, SfWaybillFeeResult result,
                                               BigDecimal beforeCost, BigDecimal beforeProfit, LocalDateTime now) {
        if (billItemRepository == null) return null;
        String fingerprint = LogisticsBillParser.sha256(("SF|SF_API_QUERY|" + query.getEnvironment() + "|"
                + query.getId()).getBytes(StandardCharsets.UTF_8));
        LogisticsBillItem existing = billItemRepository.findActiveByFingerprint(fingerprint);
        if (existing != null) return existing;
        LogisticsBillItem item = new LogisticsBillItem();
        item.setCarrierCode("SF");
        item.setSourceType("SF_API_QUERY");
        item.setSourceReference(String.valueOf(query.getId()));
        item.setSourceFingerprint(fingerprint);
        item.setWaybillNo(query.getWaybillNo());
        item.setTransactionTime(now);
        item.setTransactionType("API费用确认");
        item.setPaymentMethod("寄付");
        item.setTotalAmount(result.getAmount());
        item.setRentalOrderId(order.getId());
        item.setRentalOrderNo(order.getOrderNo());
        item.setMatchType("API_IDENTITY");
        item.setStatus("APPLIED");
        item.setBeforeSendCost(beforeCost);
        item.setBeforeOrderProfit(beforeProfit);
        item.setAfterSendCost(order.getSendCost());
        item.setAfterOrderProfit(order.getOrderProfit());
        item.setSourcePayloadJson(safeJson(result.getFeeDetailsJson()));
        item.setAppliedAt(now);
        item.setDeleteStatus(false);
        if (billItemRepository.insert(item) != 1) throw new IllegalStateException("顺丰API费用写入物流账单失败");
        return item;
    }

    private SfShipment matchingShipment(Long orderId, String waybill) {
        SfShipment result = null;
        for (SfShipment shipment : shipmentRepository.findByOrderId(orderId)) {
            if (same(waybill, shipment.getWaybillNo())) result = shipment;
        }
        return result;
    }

    private static boolean isDue(SfWaybillFeeQuery query, LocalDateTime now) {
        return (("PENDING".equals(query.getStatus()) || "RETRY".equals(query.getStatus()))
                && query.getNextQueryAt() != null && !query.getNextQueryAt().isAfter(now))
                || ("QUERYING".equals(query.getStatus()) && query.getLastAttemptAt() != null
                && !query.getLastAttemptAt().isAfter(now.minusMinutes(35)));
    }

    private static boolean deliveredExpired(SfWaybillFeeQuery query, RentalOrder order, LocalDateTime now) {
        if (!"DELIVERED".equals(order.getStatus())) return false;
        if (query.getDeliveredObservedAt() == null) {
            query.setDeliveredObservedAt(now);
            return false;
        }
        return query.getDeliveredObservedAt().plusDays(7).isBefore(now);
    }

    private static String validateCurrentOrder(SfWaybillFeeQuery query, RentalOrder order, LocalDateTime now) {
        if (order == null || Boolean.TRUE.equals(order.getDeleteStatus()) || "COMPLETED".equals(order.getStatus())
                || "CANCELLED".equals(order.getStatus())) return "ORDER_TERMINAL";
        if (!same(query.getWaybillNo(), order.getTrackingNoSend())) return "WAYBILL_CHANGED";
        if (!isZero(order.getSendCost())) return "SEND_COST_CHANGED";
        if ("SHIPPED".equals(order.getStatus())) return null;
        if ("DELIVERED".equals(order.getStatus())) {
            if (query.getDeliveredObservedAt() == null) query.setDeliveredObservedAt(now);
            return query.getDeliveredObservedAt().plusDays(7).isBefore(now) ? "DELIVERED_EXPIRED" : null;
        }
        return "ORDER_STATUS_CHANGED";
    }

    private RentalOrder requireAccessibleOrder(Long orderId) {
        RentalOrder order = orderRepository.findById(orderId);
        requireAccessible(order);
        return order;
    }

    private static void requireAccessible(RentalOrder order) {
        if (order == null || (SecurityUtils.getCurrentUser() != null && !DataScope.canViewOrder(order))) {
            throw new IllegalArgumentException("租赁订单不存在或无权访问");
        }
    }

    private String safeJson(String value) {
        if (!hasText(value)) return null;
        try { objectMapper.readTree(value); return value; }
        catch (Exception ignored) {
            try { return objectMapper.writeValueAsString(java.util.Collections.singletonMap("raw", value)); }
            catch (Exception e) { return "{}"; }
        }
    }

    private static boolean isZero(BigDecimal value) { return value != null && value.compareTo(ZERO) == 0; }
    private static boolean sameMoney(BigDecimal left, BigDecimal right) {
        return left != null && right != null && left.compareTo(right) == 0;
    }
    private static boolean same(String left, String right) {
        return hasText(left) && hasText(right) && left.trim().equals(right.trim());
    }
    private static boolean hasText(String value) { return value != null && !value.trim().isEmpty(); }
    private static String limit(String value, int max) { return value == null || value.length() <= max ? value : value.substring(0, max); }
    private static String orderMessage(String code) {
        if ("SEND_COST_CHANGED".equals(code)) return "寄件成本已被人工或其他流程修改，未覆盖";
        if ("WAYBILL_CHANGED".equals(code)) return "寄件运单已变化，未覆盖";
        if ("DELIVERED_EXPIRED".equals(code)) return "送达后超过7天，转人工核对";
        if ("ORDER_TERMINAL".equals(code)) return "订单已完结、取消或删除，停止自动回填";
        return "订单状态已变化，未覆盖";
    }
}
