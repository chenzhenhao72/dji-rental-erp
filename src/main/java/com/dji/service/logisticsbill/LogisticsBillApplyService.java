package com.dji.service.logisticsbill;

import com.dji.entity.LogisticsBillBatch;
import com.dji.entity.LogisticsBillItem;
import com.dji.entity.RentalOrder;
import com.dji.entity.SfFeeSyncChange;
import com.dji.repository.LogisticsBillBatchRepository;
import com.dji.repository.LogisticsBillItemRepository;
import com.dji.repository.RentalOrderRepository;
import com.dji.repository.SfFeeSyncChangeRepository;
import com.dji.service.RentalOrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

/** 将已确认账单短事务回填订单，并提供镜像一致的批次回滚。 */
@Service
@RequiredArgsConstructor
public class LogisticsBillApplyService {
    private final LogisticsBillBatchRepository batchRepository;
    private final LogisticsBillItemRepository itemRepository;
    private final RentalOrderRepository orderRepository;
    private final SfFeeSyncChangeRepository changeRepository;
    private final RentalOrderService rentalOrderService;

    @Transactional
    public LogisticsBillApplyResult apply(Long batchId, List<Long> itemIds) {
        if (batchId == null) throw new IllegalArgumentException("导入批次不能为空");
        List<Long> normalizedIds = normalizeIds(itemIds);
        LogisticsBillBatch batch = requireBatch(batchId);
        if ("ROLLED_BACK".equals(batch.getStatus())) throw new IllegalStateException("该批次已回滚");
        List<LogisticsBillItem> items = itemRepository.findSelectedForUpdate(batchId, normalizedIds);
        if (items.size() != normalizedIds.size()) throw new IllegalStateException("账单明细已变化，请重新预览");

        Map<Long, RentalOrder> lockedOrders = new LinkedHashMap<>();
        List<LogisticsBillItem> pending = new ArrayList<>();
        LogisticsBillApplyResult result = new LogisticsBillApplyResult();
        for (LogisticsBillItem item : items) {
            if ("APPLIED".equals(item.getStatus())) { result.setSkipped(result.getSkipped() + 1); continue; }
            if (!"PENDING_CONFIRMATION".equals(item.getStatus()))
                throw new IllegalStateException("明细不是待确认状态：" + item.getWaybillNo());
            if (item.getRentalOrderId() == null) throw new IllegalStateException("明细尚未绑定订单：" + item.getWaybillNo());
            RentalOrder order = orderRepository.findByIdForUpdate(item.getRentalOrderId());
            validateBeforeApply(item, order);
            lockedOrders.put(item.getRentalOrderId(), order);
            pending.add(item);
        }

        LocalDateTime now = LocalDateTime.now();
        for (LogisticsBillItem item : pending) {
            RentalOrder order = lockedOrders.get(item.getRentalOrderId());
            BigDecimal beforeCost = order.getSendCost();
            BigDecimal beforeProfit = order.getOrderProfit();
            order.setSendCost(item.getTotalAmount());
            rentalOrderService.calcAndFillProfit(order);
            if (orderRepository.updateById(order) != 1) throw new IllegalStateException("订单成本回填失败");

            item.setBeforeSendCost(beforeCost);
            item.setBeforeOrderProfit(beforeProfit);
            item.setAfterSendCost(order.getSendCost());
            item.setAfterOrderProfit(order.getOrderProfit());
            item.setStatus("APPLIED");
            item.setReasonCode(null);
            item.setReasonMessage(null);
            item.setAppliedAt(now);
            if (itemRepository.updateById(item) != 1) throw new IllegalStateException("账单状态更新失败");

            SfFeeSyncChange change = new SfFeeSyncChange();
            change.setRunId(batch.getBatchNo());
            change.setRentalOrderId(order.getId());
            change.setSourceType("APP_BILL");
            change.setSourceRecordId(item.getId());
            change.setBillItemId(item.getId());
            change.setBeforeSendCost(beforeCost);
            change.setBeforeOrderProfit(beforeProfit);
            change.setAfterSendCost(order.getSendCost());
            change.setAfterOrderProfit(order.getOrderProfit());
            if (changeRepository.insert(change) != 1) throw new IllegalStateException("费用审计写入失败");
            result.setApplied(result.getApplied() + 1);
        }
        batch.setAppliedCount(nvl(batch.getAppliedCount()) + result.getApplied());
        batch.setAppliedAt(now);
        batch.setStatus(itemRepository.countPending(batchId) == 0 ? "APPLIED" : "PARTIAL_APPLIED");
        if (batchRepository.updateById(batch) != 1) throw new IllegalStateException("导入批次更新失败");
        return result;
    }

    @Transactional
    public LogisticsBillApplyResult rollback(Long batchId) {
        LogisticsBillBatch batch = requireBatch(batchId);
        List<LogisticsBillItem> items = itemRepository.findAppliedForUpdate(batchId);
        Map<Long, SfFeeSyncChange> changesByItemId = new HashMap<>();
        for (SfFeeSyncChange change : changeRepository.findUnrestoredByRunIdForUpdate(batch.getBatchNo())) {
            if (change.getBillItemId() != null) changesByItemId.put(change.getBillItemId(), change);
        }
        LogisticsBillApplyResult result = new LogisticsBillApplyResult();
        LocalDateTime now = LocalDateTime.now();
        for (LogisticsBillItem item : items) {
            RentalOrder order = orderRepository.findByIdForUpdate(item.getRentalOrderId());
            if (order == null || !same(order.getSendCost(), item.getAfterSendCost())
                    || !same(order.getOrderProfit(), item.getAfterOrderProfit())) {
                item.setStatus("MANUAL_REVIEW");
                item.setReasonCode("ROLLBACK_TARGET_DRIFT");
                item.setReasonMessage("订单在回填后已被修改，未自动回滚");
                itemRepository.updateById(item);
                result.setManualReview(result.getManualReview() + 1);
                continue;
            }
            order.setSendCost(item.getBeforeSendCost());
            order.setOrderProfit(item.getBeforeOrderProfit());
            if (orderRepository.updateById(order) != 1) throw new IllegalStateException("订单回滚失败");
            item.setStatus("ROLLED_BACK");
            item.setRolledBackAt(now);
            if (itemRepository.updateById(item) != 1) throw new IllegalStateException("账单回滚状态更新失败");
            SfFeeSyncChange change = changesByItemId.get(item.getId());
            if (change != null) {
                change.setRestoredAt(now);
                if (changeRepository.updateById(change) != 1) throw new IllegalStateException("费用审计回滚标记失败");
            }
            result.setRolledBack(result.getRolledBack() + 1);
        }
        batch.setRolledBackAt(now);
        batch.setStatus(result.getManualReview() == 0 ? "ROLLED_BACK" : "PARTIAL_ROLLBACK");
        batchRepository.updateById(batch);
        return result;
    }

    private LogisticsBillBatch requireBatch(Long batchId) {
        LogisticsBillBatch batch = batchRepository.findByIdForUpdate(batchId);
        if (batch == null) throw new IllegalArgumentException("导入批次不存在");
        return batch;
    }

    private static void validateBeforeApply(LogisticsBillItem item, RentalOrder order) {
        if (order == null || Boolean.TRUE.equals(order.getDeleteStatus())) throw new IllegalStateException("订单不存在或已删除");
        if ("CANCELLED".equals(order.getStatus())) throw new IllegalStateException("已取消订单不允许回填");
        if (order.getSendCost() == null || order.getSendCost().compareTo(BigDecimal.ZERO) != 0)
            throw new IllegalStateException("订单寄件成本已变化，请重新预览");
        String current = LogisticsBillPolicy.normalizeWaybill(order.getTrackingNoSend());
        String expected = LogisticsBillPolicy.normalizeWaybill(item.getWaybillNo());
        boolean manualBlank = "MANUAL".equals(item.getMatchType()) && current.isEmpty();
        if (!expected.equals(current) && !manualBlank) throw new IllegalStateException("订单寄出运单已变化，请重新预览");
        if (item.getTotalAmount() == null || item.getTotalAmount().compareTo(BigDecimal.ZERO) <= 0)
            throw new IllegalStateException("账单金额异常");
    }

    private static List<Long> normalizeIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) throw new IllegalArgumentException("请选择需要回填的账单明细");
        LinkedHashSet<Long> unique = new LinkedHashSet<>();
        for (Long id : ids) if (id != null) unique.add(id);
        if (unique.isEmpty()) throw new IllegalArgumentException("请选择需要回填的账单明细");
        List<Long> result = new ArrayList<>(unique);
        Collections.sort(result);
        return result;
    }

    private static boolean same(BigDecimal left, BigDecimal right) {
        return left == null ? right == null : right != null && left.compareTo(right) == 0;
    }

    private static int nvl(Integer value) { return value == null ? 0 : value; }
}
