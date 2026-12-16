package com.dji.task;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.dji.common.EquipmentStatusRules;
import com.dji.entity.Equipment;
import com.dji.entity.RentalOrder;
import com.dji.repository.EquipmentRepository;
import com.dji.repository.RentalOrderRepository;
import com.dji.service.DirectShipHandoffPolicy;
import com.dji.service.EquipmentRentalStatusPolicy;
import com.dji.service.OperationMetricsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 每小时0点自动更新设备状态：
 * - 跳过 MAINTENANCE 和 DISABLED 状态的设备
 * - 如果设备有当前生效的租赁订单（today 在 [startDate - sendEstimateDays, endDate + returnEstimateDays] 区间内）→ RENTED
 * - 否则 → AVAILABLE
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class EquipmentStatusSyncTask {

    /** 与 @Scheduled 的 zone 保持一致，否则服务器时区不是上海时，跨零点这一跑会用错日期 */
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private static final String STATUS_MAINTENANCE = EquipmentStatusRules.MAINTENANCE;
    private static final String STATUS_DISABLED = EquipmentStatusRules.DISABLED;
    private static final String STATUS_SOLD = EquipmentStatusRules.SOLD;
    private static final String STATUS_RENTED = "RENTED";
    private static final String STATUS_AVAILABLE = "AVAILABLE";
    private static final String STATUS_CONFIRMED = "CONFIRMED";
    private static final String STATUS_SHIPPED = "SHIPPED";
    private static final String STATUS_DELIVERED = "DELIVERED";
    private static final String STATUS_RETURNING = "RETURNING";
    private static final String STATUS_SENT = "SENT";
    private static final Set<String> RENTED_STATUSES = new HashSet<>(
            Arrays.asList(STATUS_CONFIRMED, STATUS_SHIPPED, STATUS_DELIVERED, STATUS_RETURNING, STATUS_SENT)
    );

    private final EquipmentRepository equipmentRepository;
    private final RentalOrderRepository orderRepository;
    private final OperationMetricsService operationMetricsService;

    /**
     * 每小时执行
     */
    @Scheduled(cron = "0 0 * * * ?", zone = "Asia/Shanghai")
    public void syncEquipmentStatus() {
        long start = System.currentTimeMillis();
        boolean success = true;
        String errorMessage = null;

        try {
            LocalDate today = LocalDate.now(ZONE);
            log.info("【设备状态同步】定时任务开始，今日={}，时区=Asia/Shanghai", today);

            LambdaQueryWrapper<Equipment> eqWrapper = new LambdaQueryWrapper<>();
            eqWrapper.eq(Equipment::getDeleteStatus, false)
                    .ne(Equipment::getStatus, EquipmentStatusRules.BROKEN)
                    .ne(Equipment::getStatus, STATUS_MAINTENANCE)
                    .ne(Equipment::getStatus, STATUS_DISABLED)
                    .ne(Equipment::getStatus, STATUS_SOLD);
            List<Equipment> devices = equipmentRepository.selectList(eqWrapper).stream()
                    .filter(device -> !EquipmentStatusRules.isAutomatedMutationProtected(device.getStatus()))
                    .collect(Collectors.toList());

            if (devices.isEmpty()) {
                log.info("【设备状态同步】无设备需要更新");
                return;
            }

            LambdaQueryWrapper<RentalOrder> orderWrapper = new LambdaQueryWrapper<>();
            orderWrapper.eq(RentalOrder::getDeleteStatus, false)
                    .in(RentalOrder::getStatus, Arrays.asList(
                            STATUS_CONFIRMED,
                            STATUS_SHIPPED,
                            STATUS_DELIVERED,
                            STATUS_RETURNING,
                            STATUS_SENT
                    ));
            List<RentalOrder> allActiveOrders = orderRepository.selectList(orderWrapper);

            // COMPLETED source orders leave the regular occupancy query, but an executed
            // handoff still holds the physical unit until the linked rental begins.
            List<Long> equipmentIds = devices.stream().map(Equipment::getId).collect(Collectors.toList());
            List<RentalOrder> executedSources = orderRepository.selectList(new LambdaQueryWrapper<RentalOrder>()
                    .in(RentalOrder::getEquipmentId, equipmentIds)
                    .eq(RentalOrder::getDeleteStatus, false)
                    .lt(RentalOrder::getEndDate, today)
                    .apply("EXISTS (SELECT 1 FROM rental_order direct_target WHERE direct_target.id = "
                            + "rental_order.direct_ship_to_order_id AND direct_target.start_date > {0})", today)
                    .isNotNull(RentalOrder::getDirectShipToOrderId));
            Map<Long, RentalOrder> occupancyOrderById = new LinkedHashMap<>();
            if (allActiveOrders != null) {
                allActiveOrders.stream().filter(o -> o != null)
                        .forEach(order -> occupancyOrderById.putIfAbsent(order.getId(), order));
            }
            if (executedSources != null) {
                executedSources.stream().filter(o -> o != null && o.getDirectShipToOrderId() != null)
                        .filter(o -> !Boolean.TRUE.equals(o.getDeleteStatus()))
                        .forEach(order -> occupancyOrderById.putIfAbsent(order.getId(), order));
            }

            Map<Long, List<RentalOrder>> ordersByEquipment = occupancyOrderById.values().stream()
                    .filter(o -> o != null && o.getEquipmentId() != null)
                    .collect(Collectors.groupingBy(RentalOrder::getEquipmentId));

            int rented = 0;
            int available = 0;
            int unchanged = 0;
            int error = 0;
            List<Long> failedIds = new ArrayList<>();

            for (Equipment eq : devices) {
                try {
                    List<RentalOrder> orders = ordersByEquipment.getOrDefault(eq.getId(), Collections.emptyList());
                    // 与订单驱动同步一致：仅 CONFIRMED 及之后在途状态算在租，PENDING 不算 RENTED
                    boolean hasActive = STATUS_RENTED.equals(EquipmentRentalStatusPolicy.resolve(orders, today));

                    if (hasActive) {
                        if (!STATUS_RENTED.equals(eq.getStatus())) {
                            updateStatusOnly(eq, STATUS_RENTED);
                        } else {
                            unchanged++;
                        }
                        rented++;
                    } else {
                        if (!STATUS_AVAILABLE.equals(eq.getStatus())) {
                            updateStatusOnly(eq, STATUS_AVAILABLE);
                        } else {
                            unchanged++;
                        }
                        available++;
                    }
                } catch (Exception e) {
                    error++;
                    if (eq != null && eq.getId() != null) {
                        failedIds.add(eq.getId());
                    }
                    log.error("【设备状态同步】设备 {} 更新失败: {}", eq.getSn(), e.getMessage(), e);
                }
            }

            log.info("【设备状态同步】定时任务完成，今日={}，设备数={}，RENTED={}个，AVAILABLE={}个，UNCHANGED={}个，失败={}个",
                    today, devices.size(), rented, available, unchanged, error);
            if (!failedIds.isEmpty()) {
                log.warn("【设备状态同步】失败设备IDs={}", failedIds);
            }
            if (error > 0) {
                success = false;
                errorMessage = "任务中存在失败项，失败设备数=" + error;
            }
        } catch (Exception e) {
            success = false;
            errorMessage = e.getMessage();
            log.error("【设备状态同步】任务执行异常", e);
            throw e;
        } finally {
            long cost = System.currentTimeMillis() - start;
            operationMetricsService.recordTaskExecution("设备状态每小时同步", success, cost, errorMessage);
        }
    }

    /**
     * 只更新状态列。
     *
     * <p>不能用 updateById：那会把查出来的整个实体写回去，连 current_holder_* 一起带上。
     * 设备持有人同步任务也在写这批行，两个任务都用整实体回写的话，
     * 后提交的那个会拿自己读到的旧值盖掉对方刚写进去的结果。</p>
     */
    private void updateStatusOnly(Equipment equipment, String status) {
        equipmentRepository.update(null, new UpdateWrapper<Equipment>()
                .eq("id", equipment.getId())
                .notIn("status", EquipmentStatusRules.MAINTENANCE, EquipmentStatusRules.BROKEN,
                        EquipmentStatusRules.DISABLED, EquipmentStatusRules.SOLD)
                .set("status", status));
        equipment.setStatus(status);
    }

    /**
     * 判断今日是否在租赁完整周期内
     */
    private boolean isInRentalPeriod(RentalOrder order, LocalDate today, List<RentalOrder> equipmentOrders) {
        if (order == null || order.getStartDate() == null || order.getEndDate() == null) {
            return false;
        }

        LocalDate effectiveStart = order.getStartDate();
        if (order.getSendEstimateDays() != null && order.getSendEstimateDays() > 0) {
            effectiveStart = effectiveStart.minusDays(order.getSendEstimateDays());
        }

        LocalDate effectiveEnd = order.getEndDate();
        if (order.getReturnEstimateDays() != null && order.getReturnEstimateDays() > 0) {
            effectiveEnd = effectiveEnd.plusDays(order.getReturnEstimateDays());
        }

        if (!effectiveStart.isAfter(today) && !effectiveEnd.isBefore(today)) {
            return true;
        }
        return equipmentOrders != null && equipmentOrders.stream().anyMatch(other ->
                DirectShipHandoffPolicy.occupiesExecutedDirectShipGap(order, other, today)
                        || DirectShipHandoffPolicy.occupiesExecutedDirectShipGap(other, order, today));
    }
}
