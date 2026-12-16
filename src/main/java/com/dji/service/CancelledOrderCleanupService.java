package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.dji.common.PageVO;
import com.dji.entity.CancelledOrderCleanupHistory;
import com.dji.entity.RentalOrder;
import com.dji.repository.CancelledOrderCleanupHistoryRepository;
import com.dji.repository.RentalOrderRepository;
import com.dji.security.DataScope;
import com.dji.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

@Service
@RequiredArgsConstructor
public class CancelledOrderCleanupService {

    public static final String CLEANUP_TYPE_SCHEDULED = "SCHEDULED";
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final RentalOrderRepository rentalOrderRepository;
    private final CancelledOrderCleanupHistoryRepository historyRepository;

    /**
     * 在一个事务内锁定、留存摘要并逻辑删除一批订单；任一步失败会整批回滚。
     */
    @Transactional
    public int cleanupBatch(LocalDateTime cutoff, String taskBatch, int batchSize) {
        if (cutoff == null) throw new IllegalArgumentException("清理截止时间不能为空");
        if (taskBatch == null || taskBatch.trim().isEmpty()) throw new IllegalArgumentException("任务批次不能为空");
        if (batchSize <= 0) throw new IllegalArgumentException("批量大小必须大于0");

        List<RentalOrder> orders = rentalOrderRepository.findCancelledOrdersForCleanup(cutoff, batchSize);
        LocalDateTime deletedAt = LocalDateTime.now(ZONE);
        for (RentalOrder order : orders) {
            CancelledOrderCleanupHistory history = toHistory(order, taskBatch, deletedAt);
            int historyInserted = historyRepository.insert(history);
            if (historyInserted != 1) {
                throw new IllegalStateException("订单清理历史写入失败，orderId=" + order.getId());
            }
            int deleted = rentalOrderRepository.deleteById(order.getId());
            if (deleted != 1) {
                throw new IllegalStateException("订单逻辑删除失败，orderId=" + order.getId());
            }
        }
        return orders.size();
    }

    public PageVO<CancelledOrderCleanupHistory> pageHistory(long current,
                                                             long size,
                                                             String keyword,
                                                             LocalDate deletedStart,
                                                             LocalDate deletedEnd) {
        long safeCurrent = current <= 0 ? 1 : current;
        long safeSize = size <= 0 ? 20 : Math.min(size, 100);
        LambdaQueryWrapper<CancelledOrderCleanupHistory> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.trim().isEmpty()) {
            String value = keyword.trim();
            wrapper.and(w -> w.like(CancelledOrderCleanupHistory::getOrderNo, value)
                    .or().like(CancelledOrderCleanupHistory::getEquipmentSn, value)
                    .or().like(CancelledOrderCleanupHistory::getEquipmentName, value)
                    .or().like(CancelledOrderCleanupHistory::getCustomerName, value));
        }
        if (deletedStart != null) {
            wrapper.ge(CancelledOrderCleanupHistory::getDeletedAt, deletedStart.atStartOfDay());
        }
        if (deletedEnd != null) {
            wrapper.lt(CancelledOrderCleanupHistory::getDeletedAt, deletedEnd.plusDays(1).atStartOfDay());
        }
        if (!DataScope.canViewAllOrders()) {
            Long userId = SecurityUtils.getCurrentUserId();
            wrapper.eq(CancelledOrderCleanupHistory::getOriginalCreateUser,
                    userId == null ? -1L : userId);
        }
        wrapper.orderByDesc(CancelledOrderCleanupHistory::getDeletedAt)
                .orderByDesc(CancelledOrderCleanupHistory::getRentalOrderId);
        Page<CancelledOrderCleanupHistory> page = new Page<>(safeCurrent, safeSize);
        return PageVO.of(historyRepository.selectPage(page, wrapper));
    }

    private static CancelledOrderCleanupHistory toHistory(RentalOrder order,
                                                           String taskBatch,
                                                           LocalDateTime deletedAt) {
        CancelledOrderCleanupHistory history = new CancelledOrderCleanupHistory();
        history.setRentalOrderId(order.getId());
        history.setOrderNo(order.getOrderNo());
        history.setEquipmentSn(order.getEquipmentSn());
        history.setEquipmentName(order.getEquipmentName());
        history.setCustomerName(order.getCustomerName());
        history.setStartDate(order.getStartDate());
        history.setEndDate(order.getEndDate());
        history.setRentalDays(order.getRentalDays());
        history.setOriginalCreateUser(order.getCreateUser());
        history.setCancelledAt(firstNonNull(order.getCancelledAt(), order.getModifyTime(), order.getCreateTime()));
        history.setDeletedAt(deletedAt);
        history.setTaskBatch(taskBatch);
        history.setCleanupType(CLEANUP_TYPE_SCHEDULED);
        return history;
    }

    private static LocalDateTime firstNonNull(LocalDateTime first, LocalDateTime second, LocalDateTime third) {
        if (first != null) return first;
        if (second != null) return second;
        return third;
    }
}
