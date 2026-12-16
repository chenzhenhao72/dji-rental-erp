package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.common.OrderDateConflict;
import com.dji.entity.NiuniuOrderSnapshot;
import com.dji.entity.RentalOrder;
import com.dji.entity.DepositPlatform;
import com.dji.repository.DepositPlatformRepository;
import com.dji.repository.NiuniuOrderSnapshotRepository;
import com.dji.repository.RentalOrderRepository;
import com.dji.security.DataScope;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class RentalRiskEnrichmentService {

    private final RentalOrderRepository rentalOrderRepository;
    private final NiuniuOrderSnapshotRepository snapshotRepository;
    private final DepositPlatformRepository depositPlatformRepository;

    /** 批量补齐页面风险摘要；订单和冲突候选均继续应用当前数据范围。 */
    public void enrich(List<RentalOrder> orders) {
        if (orders == null || orders.isEmpty()) return;
        Set<Long> orderIds = orders.stream().map(RentalOrder::getId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Set<String> depositNos = orders.stream().map(RentalOrder::getNiuniuDepositNo)
                .filter(StringUtils::hasText).map(String::trim).collect(Collectors.toSet());

        List<NiuniuOrderSnapshot> snapshots = Collections.emptyList();
        if (!orderIds.isEmpty() || !depositNos.isEmpty()) {
            LambdaQueryWrapper<NiuniuOrderSnapshot> wrapper = new LambdaQueryWrapper<>();
            if (!orderIds.isEmpty() && !depositNos.isEmpty()) {
                wrapper.and(w -> w.in(NiuniuOrderSnapshot::getRentalOrderId, orderIds)
                        .or().in(NiuniuOrderSnapshot::getExternalOrderNo, depositNos));
            } else if (!orderIds.isEmpty()) {
                wrapper.in(NiuniuOrderSnapshot::getRentalOrderId, orderIds);
            } else {
                wrapper.in(NiuniuOrderSnapshot::getExternalOrderNo, depositNos);
            }
            wrapper.eq(NiuniuOrderSnapshot::getDeleteStatus, false);
            snapshots = snapshotRepository.selectList(wrapper);
        }

        Set<Long> equipmentIds = orders.stream().map(RentalOrder::getEquipmentId)
                .filter(Objects::nonNull).filter(id -> id > 0).collect(Collectors.toSet());
        List<RentalOrder> conflictCandidates = Collections.emptyList();
        if (!equipmentIds.isEmpty()) {
            LambdaQueryWrapper<RentalOrder> wrapper = new LambdaQueryWrapper<RentalOrder>()
                    .in(RentalOrder::getEquipmentId, equipmentIds)
                    .ne(RentalOrder::getStatus, "CANCELLED")
                    .eq(RentalOrder::getDeleteStatus, false)
                    .isNotNull(RentalOrder::getStartDate)
                    .isNotNull(RentalOrder::getEndDate);
            DataScope.applyOrderOwnerScope(wrapper);
            conflictCandidates = rentalOrderRepository.selectList(wrapper);
        }
        Set<Long> depositPlatformIds = orders.stream().map(RentalOrder::getDepositPlatformId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        List<DepositPlatform> activePlatforms = depositPlatformIds.isEmpty() ? Collections.emptyList()
                : depositPlatformRepository.selectList(new LambdaQueryWrapper<DepositPlatform>()
                        .in(DepositPlatform::getId, depositPlatformIds)
                        .eq(DepositPlatform::getDeleteStatus, false));
        Set<Long> resolvedPlatformIds = activePlatforms.stream()
                .filter(platform -> StringUtils.hasText(platform.getCode()))
                .map(DepositPlatform::getId).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<Long> niuniuPlatformIds = activePlatforms.stream()
                .filter(platform -> StringUtils.hasText(platform.getCode()))
                .filter(platform -> DepositPlatform.CODE_NIUNIU.equalsIgnoreCase(platform.getCode()))
                .map(DepositPlatform::getId).collect(Collectors.toSet());
        apply(orders, snapshots, conflictCandidates, niuniuPlatformIds, resolvedPlatformIds);
    }

    static void apply(List<RentalOrder> orders, List<NiuniuOrderSnapshot> snapshots,
                      List<RentalOrder> conflictCandidates) {
        apply(orders, snapshots, conflictCandidates, Collections.emptySet());
    }

    static void apply(List<RentalOrder> orders, List<NiuniuOrderSnapshot> snapshots,
                      List<RentalOrder> conflictCandidates, Set<Long> niuniuPlatformIds) {
        apply(orders, snapshots, conflictCandidates, niuniuPlatformIds, niuniuPlatformIds);
    }

    static void apply(List<RentalOrder> orders, List<NiuniuOrderSnapshot> snapshots,
                      List<RentalOrder> conflictCandidates, Set<Long> niuniuPlatformIds,
                      Set<Long> resolvedPlatformIds) {
        Map<Long, NiuniuOrderSnapshot> byId = snapshots == null ? Collections.emptyMap()
                : snapshots.stream().filter(Objects::nonNull)
                .filter(snapshot -> snapshot.getRentalOrderId() != null)
                .collect(Collectors.toMap(NiuniuOrderSnapshot::getRentalOrderId, Function.identity(),
                        RentalRiskEnrichmentService::newer));
        Map<String, NiuniuOrderSnapshot> byNo = snapshots == null ? Collections.emptyMap()
                : snapshots.stream().filter(Objects::nonNull)
                .filter(snapshot -> StringUtils.hasText(snapshot.getExternalOrderNo()))
                .collect(Collectors.toMap(snapshot -> snapshot.getExternalOrderNo().trim(), Function.identity(),
                        RentalRiskEnrichmentService::newer));
        Map<Long, List<RentalOrder>> byEquipment = conflictCandidates == null ? Collections.emptyMap()
                : conflictCandidates.stream().filter(Objects::nonNull)
                .filter(order -> order.getEquipmentId() != null)
                .collect(Collectors.groupingBy(RentalOrder::getEquipmentId));

        for (RentalOrder order : orders) {
            if (order == null) continue;
            boolean actionable = NiuniuOrderService.isRiskActionableStatus(order.getStatus());
            Long platformId = order.getDepositPlatformId();
            boolean platformResolved = platformId != null && resolvedPlatformIds != null
                    && resolvedPlatformIds.contains(platformId);
            boolean required = platformResolved
                    ? niuniuPlatformIds != null && niuniuPlatformIds.contains(platformId)
                    : isNiuniuRequired(order);
            order.setNiuniuRequired(required);
            order.setNiuniuUnprotected(actionable && required && !StringUtils.hasText(order.getNiuniuDepositNo()));
            order.setNiuniuSharedRisk(false);
            order.setNiuniuDeepRisk(false);

            NiuniuOrderSnapshot snapshot = order.getId() == null ? null : byId.get(order.getId());
            if (snapshot == null && StringUtils.hasText(order.getNiuniuDepositNo())) {
                snapshot = byNo.get(order.getNiuniuDepositNo().trim());
            }
            if (snapshot != null) {
                // 缓存快照保持可查，但只在当前免押平台为牛牛时作为页面风险展示。
                order.setNiuniuExternalStatus(snapshot.getExternalStatus());
                order.setNiuniuExternalOrderStatus(snapshot.getExternalOrderStatus());
                order.setNiuniuSharedRisk(actionable && required && Boolean.TRUE.equals(snapshot.getSharedRiskFlag()));
                order.setNiuniuDeepRisk(actionable && required && Boolean.TRUE.equals(snapshot.getDeepRiskFlag()));
                order.setNiuniuRiskCheckedAt(snapshot.getRiskCheckedAt());
            }
            order.setScheduleConflict(actionable && hasConflict(order,
                    byEquipment.get(order.getEquipmentId())));
        }
    }

    static boolean isNiuniuRequired(RentalOrder order) {
        if (order == null) return false;
        // 页面/计划中可识别的平台快照优先；旧押金类型可能在切换平台后残留。
        if (StringUtils.hasText(order.getDepositPlatformName())) {
            return order.getDepositPlatformName().contains("牛牛");
        }
        if ("FREE".equalsIgnoreCase(order.getDepositType())
                || "NIUNIU".equalsIgnoreCase(order.getDepositType())) return true;
        return false;
    }

    static boolean isNiuniuRequired(RentalOrder order, String activePlatformCode) {
        if (StringUtils.hasText(activePlatformCode)) {
            return DepositPlatform.CODE_NIUNIU.equalsIgnoreCase(activePlatformCode);
        }
        return isNiuniuRequired(order);
    }

    private static boolean hasConflict(RentalOrder current, List<RentalOrder> candidates) {
        if (current.getId() == null || current.getStartDate() == null || current.getEndDate() == null
                || candidates == null) return false;
        for (RentalOrder candidate : candidates) {
            if (candidate == null || Objects.equals(current.getId(), candidate.getId())) continue;
            if (OrderDateConflict.overlapsInclusive(current.getStartDate(), current.getEndDate(),
                    candidate.getStartDate(), candidate.getEndDate())) return true;
        }
        return false;
    }

    private static NiuniuOrderSnapshot newer(NiuniuOrderSnapshot left, NiuniuOrderSnapshot right) {
        if (left.getLastSyncTime() == null) return right;
        if (right.getLastSyncTime() == null) return left;
        return right.getLastSyncTime().isAfter(left.getLastSyncTime()) ? right : left;
    }
}
