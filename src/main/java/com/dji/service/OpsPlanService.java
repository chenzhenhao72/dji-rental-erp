package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.dji.common.vo.AdjacentRenterVO;
import com.dji.common.vo.OpsLogVO;
import com.dji.common.vo.OpsPlanItemVO;
import com.dji.common.vo.OpsPlanVO;
import com.dji.common.vo.PlannedDirectShipVO;
import com.dji.entity.AuditLog;
import com.dji.entity.EquipmentDirectShipPlan;
import com.dji.entity.NiuniuOrderSnapshot;
import com.dji.entity.RentalOrder;
import com.dji.entity.User;
import com.dji.repository.AuditLogRepository;
import com.dji.repository.NiuniuOrderSnapshotRepository;
import com.dji.repository.RentalOrderRepository;
import com.dji.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;
import java.util.stream.Collectors;

import static java.util.Arrays.asList;

/**
 * 运营计划服务
 * <p>根据时间范围查询寄出/寄回待办事项，支持逾期标红判断。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OpsPlanService {

    private final RentalOrderRepository rentalOrderRepository;
    private final NiuniuOrderSnapshotRepository niuniuOrderSnapshotRepository;
    private final UserRepository userRepository;
    private final AuditLogRepository auditLogRepository;
    private final com.dji.repository.EquipmentRepository equipmentRepository;
    private final com.dji.repository.CategoryRepository categoryRepository;
    private final LogisticsAutoAdvanceService logisticsAutoAdvanceService;
    private final RentalRiskEnrichmentService rentalRiskEnrichmentService;
    private final OrderAccessoryService orderAccessoryService;
    /** 字段注入避免改变既有单测构造器；生产容器中该依赖必需。 */
    @Autowired
    private com.dji.repository.EquipmentDirectShipPlanRepository equipmentDirectShipPlanRepository;

    /** 寄出截止时间：计划日 18:00 */
    private static final LocalTime SHIP_DEADLINE = LocalTime.of(18, 0);
    /** 寄回截止时间：endDate+1 日 16:00 */
    private static final LocalTime RETURN_DEADLINE = LocalTime.of(16, 0);

    /**
     * 获取运营计划
     * @param scope today | tomorrow | 3days | 7days
     */
    public OpsPlanVO getPlan(String scope) {
        LocalDate today = LocalDate.now();
        LocalDate scopeStart = today;
        LocalDate scopeEnd;

        switch (scope) {
            case "tomorrow":
                scopeEnd = today.plusDays(1);
                scopeStart = today.plusDays(1);
                break;
            case "dayafter":
                scopeEnd = today.plusDays(2);
                scopeStart = today.plusDays(2);
                break;
            case "3days":
                scopeEnd = today.plusDays(2);
                break;
            case "7days":
                scopeEnd = today.plusDays(6);
                break;
            default: // today
                scopeEnd = today;
        }

        List<OpsPlanItemVO> toShip = buildToShip(today, scopeStart, scopeEnd);
        List<OpsPlanItemVO> toDeliver = buildToDeliver(today, scopeStart, scopeEnd);
        List<OpsPlanItemVO> toReturn = buildToReturn(today, scopeStart, scopeEnd);
        List<OpsPlanItemVO> toComplete = buildToComplete(today, scopeStart, scopeEnd);

        List<OpsPlanItemVO> allPlanItems = new ArrayList<>();
        allPlanItems.addAll(toShip);
        allPlanItems.addAll(toDeliver);
        allPlanItems.addAll(toReturn);
        allPlanItems.addAll(toComplete);
        enrichAdjacentRenters(allPlanItems);
        fillPlannedDirectShips(allPlanItems);

        int toShipOverdueCount = (int) toShip.stream().filter(OpsPlanItemVO::isOverdue).count();
        int toDeliverOverdueCount = (int) toDeliver.stream().filter(OpsPlanItemVO::isOverdue).count();
        int toReturnOverdueCount = (int) toReturn.stream().filter(OpsPlanItemVO::isOverdue).count();
        int toCompleteOverdueCount = (int) toComplete.stream().filter(OpsPlanItemVO::isOverdue).count();

        Comparator<OpsPlanItemVO> comp = Comparator
                .comparing(OpsPlanItemVO::isOverdue).reversed()
                .thenComparing(OpsPlanItemVO::getPlanDate);

        toShip.sort(comp);
        toDeliver.sort(comp);
        toReturn.sort(comp);
        toComplete.sort(comp);

        OpsPlanVO vo = new OpsPlanVO();
        vo.setToShip(toShip);
        vo.setToDeliver(toDeliver);
        vo.setToReturn(toReturn);
        vo.setToComplete(toComplete);
        vo.setToShipOverdueCount(toShipOverdueCount);
        vo.setToDeliverOverdueCount(toDeliverOverdueCount);
        vo.setToReturnOverdueCount(toReturnOverdueCount);
        vo.setToCompleteOverdueCount(toCompleteOverdueCount);
        return vo;
    }

    /**
     * 一次查询本次计划涉及设备的全部可见订单，再按设备内租期顺序补齐上下租客。
     * 查询继续应用订单数据权限，避免从相邻订单摘要侧漏其它用户不可见的订单。
     */
    private void enrichAdjacentRenters(List<OpsPlanItemVO> planItems) {
        Set<Long> equipmentIds = planItems.stream()
                .map(OpsPlanItemVO::getEquipmentId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (equipmentIds.isEmpty()) {
            return;
        }

        LambdaQueryWrapper<RentalOrder> wrapper = new LambdaQueryWrapper<RentalOrder>()
                .in(RentalOrder::getEquipmentId, equipmentIds)
                .isNotNull(RentalOrder::getStartDate)
                .ne(RentalOrder::getStatus, "CANCELLED")
                .eq(RentalOrder::getDeleteStatus, false);
        applyDataPermission(wrapper);
        List<RentalOrder> visibleOrders = rentalOrderRepository.selectList(wrapper);
        rentalRiskEnrichmentService.enrich(visibleOrders);
        assignAdjacentRenters(planItems, visibleOrders);
        applyCurrentRiskFields(planItems, visibleOrders);
    }

    private static void applyCurrentRiskFields(List<OpsPlanItemVO> planItems, List<RentalOrder> orders) {
        Map<Long, RentalOrder> byId = orders.stream().filter(order -> order.getId() != null)
                .collect(Collectors.toMap(RentalOrder::getId, order -> order, (left, right) -> left));
        for (OpsPlanItemVO item : planItems) {
            RentalOrder order = item == null ? null : byId.get(item.getId());
            if (order == null) continue;
            item.setNiuniuRequired(order.isNiuniuRequired());
            item.setNiuniuUnprotected(order.isNiuniuUnprotected());
            item.setScheduleConflict(order.isScheduleConflict());
            item.setNiuniuSharedRisk(order.isNiuniuSharedRisk());
            item.setNiuniuDeepRisk(order.isNiuniuDeepRisk());
            item.setNiuniuRiskCheckedAt(order.getNiuniuRiskCheckedAt());
            item.setNiuniuExternalStatus(order.getNiuniuExternalStatus());
            item.setNiuniuExternalOrderStatus(order.getNiuniuExternalOrderStatus());
        }
    }

    /**
     * 按本次页面实际会展示的当前/相邻租赁订单批量读取牛牛快照，避免卡片逐条查询。
     * 快照只会附加到已经通过订单数据权限过滤的摘要，不扩大可见订单范围。
     */
    private void enrichNiuniuStatuses(List<OpsPlanItemVO> planItems) {
        Set<Long> rentalOrderIds = new HashSet<>();
        Set<String> depositNos = new HashSet<>();
        for (OpsPlanItemVO item : planItems) {
            collectNiuniuLookup(item == null ? null : item.getId(),
                    item == null ? null : item.getNiuniuDepositNo(), rentalOrderIds, depositNos);
            if (item != null) {
                collectNiuniuLookup(item.getPreviousRenter(), rentalOrderIds, depositNos);
                collectNiuniuLookup(item.getNextRenter(), rentalOrderIds, depositNos);
            }
        }
        if (rentalOrderIds.isEmpty() && depositNos.isEmpty()) {
            return;
        }

        LambdaQueryWrapper<NiuniuOrderSnapshot> wrapper = new LambdaQueryWrapper<>();
        if (!rentalOrderIds.isEmpty() && !depositNos.isEmpty()) {
            wrapper.and(w -> w.in(NiuniuOrderSnapshot::getRentalOrderId, rentalOrderIds)
                    .or().in(NiuniuOrderSnapshot::getExternalOrderNo, depositNos));
        } else if (!rentalOrderIds.isEmpty()) {
            wrapper.in(NiuniuOrderSnapshot::getRentalOrderId, rentalOrderIds);
        } else {
            wrapper.in(NiuniuOrderSnapshot::getExternalOrderNo, depositNos);
        }
        wrapper.eq(NiuniuOrderSnapshot::getDeleteStatus, false);
        applyNiuniuStatuses(planItems, niuniuOrderSnapshotRepository.selectList(wrapper));
    }

    private static void collectNiuniuLookup(AdjacentRenterVO renter, Set<Long> ids, Set<String> nos) {
        if (renter != null) {
            collectNiuniuLookup(renter.getId(), renter.getNiuniuDepositNo(), ids, nos);
        }
    }

    private static void collectNiuniuLookup(Long rentalOrderId, String depositNo,
                                            Set<Long> ids, Set<String> nos) {
        if (rentalOrderId != null) ids.add(rentalOrderId);
        if (org.springframework.util.StringUtils.hasText(depositNo)) nos.add(depositNo.trim());
    }

    /** 纯内存状态回填，优先使用明确的 rentalOrderId，兼容按免押号同步但尚未补关联ID的旧快照。 */
    static void applyNiuniuStatuses(List<OpsPlanItemVO> planItems, List<NiuniuOrderSnapshot> snapshots) {
        if (planItems == null || planItems.isEmpty() || snapshots == null || snapshots.isEmpty()) return;
        Map<Long, NiuniuOrderSnapshot> byRentalOrderId = snapshots.stream()
                .filter(Objects::nonNull)
                .filter(snapshot -> snapshot.getRentalOrderId() != null)
                .collect(Collectors.toMap(NiuniuOrderSnapshot::getRentalOrderId, snapshot -> snapshot,
                        OpsPlanService::newerNiuniuSnapshot));
        Map<String, NiuniuOrderSnapshot> byDepositNo = snapshots.stream()
                .filter(Objects::nonNull)
                .filter(snapshot -> org.springframework.util.StringUtils.hasText(snapshot.getExternalOrderNo()))
                .collect(Collectors.toMap(snapshot -> snapshot.getExternalOrderNo().trim(), snapshot -> snapshot,
                        OpsPlanService::newerNiuniuSnapshot));

        for (OpsPlanItemVO item : planItems) {
            if (item == null) continue;
            NiuniuOrderSnapshot current = findNiuniuSnapshot(item.getId(), item.getNiuniuDepositNo(),
                    byRentalOrderId, byDepositNo);
            if (current != null) {
                item.setNiuniuExternalStatus(current.getExternalStatus());
                item.setNiuniuExternalOrderStatus(current.getExternalOrderStatus());
            }
            applyNiuniuStatus(item.getPreviousRenter(), byRentalOrderId, byDepositNo);
            applyNiuniuStatus(item.getNextRenter(), byRentalOrderId, byDepositNo);
        }
    }

    private static NiuniuOrderSnapshot newerNiuniuSnapshot(NiuniuOrderSnapshot left,
                                                            NiuniuOrderSnapshot right) {
        if (left.getLastSyncTime() == null) return right;
        if (right.getLastSyncTime() == null) return left;
        return right.getLastSyncTime().isAfter(left.getLastSyncTime()) ? right : left;
    }

    private static void applyNiuniuStatus(AdjacentRenterVO renter,
                                          Map<Long, NiuniuOrderSnapshot> byRentalOrderId,
                                          Map<String, NiuniuOrderSnapshot> byDepositNo) {
        if (renter == null) return;
        NiuniuOrderSnapshot snapshot = findNiuniuSnapshot(renter.getId(), renter.getNiuniuDepositNo(),
                byRentalOrderId, byDepositNo);
        if (snapshot != null) {
            renter.setNiuniuExternalStatus(snapshot.getExternalStatus());
            renter.setNiuniuExternalOrderStatus(snapshot.getExternalOrderStatus());
        }
    }

    private static NiuniuOrderSnapshot findNiuniuSnapshot(Long rentalOrderId, String depositNo,
                                                           Map<Long, NiuniuOrderSnapshot> byRentalOrderId,
                                                           Map<String, NiuniuOrderSnapshot> byDepositNo) {
        NiuniuOrderSnapshot snapshot = rentalOrderId == null ? null : byRentalOrderId.get(rentalOrderId);
        if (snapshot == null && org.springframework.util.StringUtils.hasText(depositNo)) {
            snapshot = byDepositNo.get(depositNo.trim());
        }
        return snapshot;
    }

    /** 纯内存相邻关系计算，供单元测试覆盖稳定排序、状态排除和冲突识别。 */
    static void assignAdjacentRenters(List<OpsPlanItemVO> planItems, List<RentalOrder> candidateOrders) {
        if (planItems == null || planItems.isEmpty() || candidateOrders == null) {
            return;
        }

        Comparator<RentalOrder> timelineComparator = Comparator
                .comparing(RentalOrder::getStartDate)
                .thenComparing(RentalOrder::getEndDate,
                        Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(RentalOrder::getId,
                        Comparator.nullsLast(Comparator.naturalOrder()));

        Map<Long, List<RentalOrder>> byEquipment = candidateOrders.stream()
                .filter(Objects::nonNull)
                .filter(order -> order.getEquipmentId() != null)
                .filter(order -> order.getStartDate() != null)
                .filter(order -> !"CANCELLED".equals(order.getStatus()))
                .filter(order -> !Boolean.TRUE.equals(order.getDeleteStatus()))
                .collect(Collectors.groupingBy(RentalOrder::getEquipmentId));
        byEquipment.values().forEach(orders -> orders.sort(timelineComparator));

        for (OpsPlanItemVO item : planItems) {
            if (item == null || item.getId() == null || item.getEquipmentId() == null) {
                continue;
            }
            List<RentalOrder> timeline = byEquipment.get(item.getEquipmentId());
            if (timeline == null || timeline.isEmpty()) {
                continue;
            }
            int currentIndex = -1;
            for (int i = 0; i < timeline.size(); i++) {
                if (Objects.equals(item.getId(), timeline.get(i).getId())) {
                    currentIndex = i;
                    break;
                }
            }
            if (currentIndex < 0) {
                continue;
            }
            if (currentIndex > 0) {
                RentalOrder previous = timeline.get(currentIndex - 1);
                item.setPreviousRenter(toAdjacentRenter(previous,
                        overlapsPrevious(previous, item)));
            }
            if (currentIndex + 1 < timeline.size()) {
                RentalOrder next = timeline.get(currentIndex + 1);
                item.setNextRenter(toAdjacentRenter(next, overlapsNext(item, next)));
            }
        }
    }

    private static boolean overlapsPrevious(RentalOrder previous, OpsPlanItemVO current) {
        return previous.getEndDate() != null && current.getStartDate() != null
                && !previous.getEndDate().isBefore(current.getStartDate());
    }

    private static boolean overlapsNext(OpsPlanItemVO current, RentalOrder next) {
        return current.getEndDate() != null && next.getStartDate() != null
                && !next.getStartDate().isAfter(current.getEndDate());
    }

    private static AdjacentRenterVO toAdjacentRenter(RentalOrder order, boolean overlapping) {
        AdjacentRenterVO vo = new AdjacentRenterVO();
        vo.setId(order.getId());
        vo.setOrderNo(order.getOrderNo());
        vo.setSourceShopName(order.getSourceShopName());
        vo.setPlatformMerchantName(order.getPlatformMerchantName());
        vo.setCustomerName(order.getCustomerName());
        vo.setCustomerMobile(order.getCustomerMobile());
        vo.setStartDate(order.getStartDate());
        vo.setEndDate(order.getEndDate());
        vo.setStatus(order.getStatus());
        vo.setNiuniuDepositNo(order.getNiuniuDepositNo());
        vo.setNiuniuExternalStatus(order.getNiuniuExternalStatus());
        vo.setNiuniuExternalOrderStatus(order.getNiuniuExternalOrderStatus());
        vo.setNiuniuRequired(order.isNiuniuRequired());
        vo.setNiuniuUnprotected(order.isNiuniuUnprotected());
        vo.setScheduleConflict(order.isScheduleConflict());
        vo.setNiuniuSharedRisk(order.isNiuniuSharedRisk());
        vo.setNiuniuDeepRisk(order.isNiuniuDeepRisk());
        vo.setNiuniuRiskCheckedAt(order.getNiuniuRiskCheckedAt());
        vo.setTrackingNoSend(order.getTrackingNoSend());
        vo.setTrackingNoReturn(order.getTrackingNoReturn());
        vo.setTotalRentalFee(order.getTotalRentalFee());
        vo.setOverlapping(overlapping);
        return vo;
    }

    /** 数据权限：与订单列表一致（admin 或 rental-order:view-all 看全量） */
    private void applyDataPermission(LambdaQueryWrapper<RentalOrder> wrapper) {
        com.dji.security.DataScope.applyOrderOwnerScope(wrapper);
    }

    /** 构建寄出待办 */
    private List<OpsPlanItemVO> buildToShip(LocalDate today, LocalDate scopeStart, LocalDate scopeEnd) {
        LambdaQueryWrapper<RentalOrder> wrapper = new LambdaQueryWrapper<RentalOrder>()
                .eq(RentalOrder::getStatus, "CONFIRMED")
                .eq(RentalOrder::getDeleteStatus, false);
        applyDataPermission(wrapper);
        List<RentalOrder> orders = rentalOrderRepository.selectList(wrapper);

        List<OpsPlanItemVO> result = new ArrayList<>();
        for (RentalOrder order : orders) {
            if (order.getStartDate() == null) continue;
            int offset = RentalOrderService.normalizeEstimateDays(order.getSendEstimateDays(), "发货时效", order.getPickupMethod());
            LocalDate planDate = order.getStartDate().minusDays(offset);

            if (!isInScope(planDate, today, scopeStart, scopeEnd)) continue;

            boolean overdue = isShipOverdue(planDate, today);
            result.add(toItem(order, planDate, "SHIP", overdue));
        }
        fillAccessorySummary(result);
        fillDirectShipTarget(result);
        return result;
    }

    /** 构建寄回待办：planDate 固定为 endDate+1（退货时效只影响完结待办） */
    private List<OpsPlanItemVO> buildToReturn(LocalDate today, LocalDate scopeStart, LocalDate scopeEnd) {
        LambdaQueryWrapper<RentalOrder> wrapper = new LambdaQueryWrapper<RentalOrder>()
                .eq(RentalOrder::getStatus, "DELIVERED")
                .eq(RentalOrder::getDeleteStatus, false);
        applyDataPermission(wrapper);
        List<RentalOrder> orders = rentalOrderRepository.selectList(wrapper);

        List<OpsPlanItemVO> result = new ArrayList<>();
        for (RentalOrder order : orders) {
            if (order.getEndDate() == null) continue;
            LocalDate planDate = order.getEndDate().plusDays(1);
            if (!isInScope(planDate, today, scopeStart, scopeEnd)) continue;

            boolean overdue = isReturnOverdue(planDate, today);
            result.add(toItem(order, planDate, "RETURN", overdue));
        }
        fillAccessorySummary(result);
        fillDirectShipTarget(result);
        return result;
    }

    /** 构建送达待办：SHIPPED 状态，需确认送达 */
    private List<OpsPlanItemVO> buildToDeliver(LocalDate today, LocalDate scopeStart, LocalDate scopeEnd) {
        LambdaQueryWrapper<RentalOrder> wrapper = new LambdaQueryWrapper<RentalOrder>()
                .eq(RentalOrder::getStatus, "SHIPPED")
                .eq(RentalOrder::getDeleteStatus, false);
        applyDataPermission(wrapper);
        List<RentalOrder> orders = rentalOrderRepository.selectList(wrapper);

        List<OpsPlanItemVO> result = new ArrayList<>();
        for (RentalOrder order : orders) {
            if (order.getStartDate() == null) continue;
            LocalDate planDate = order.getStartDate().minusDays(1);

            if (!isInScope(planDate, today, scopeStart, scopeEnd)) continue;

            boolean overdue = isShipOverdue(planDate, today);
            result.add(toItem(order, planDate, "DELIVER", overdue));
        }
        fillAccessorySummary(result);
        fillDirectShipTarget(result);
        return result;
    }

    /** 构建完结待办：RETURNING 状态，需完成订单 */
    private List<OpsPlanItemVO> buildToComplete(LocalDate today, LocalDate scopeStart, LocalDate scopeEnd) {
        LambdaQueryWrapper<RentalOrder> wrapper = new LambdaQueryWrapper<RentalOrder>()
                .eq(RentalOrder::getStatus, "RETURNING")
                .eq(RentalOrder::getDeleteStatus, false);
        applyDataPermission(wrapper);
        List<RentalOrder> orders = rentalOrderRepository.selectList(wrapper);

        List<OpsPlanItemVO> result = new ArrayList<>();
        for (RentalOrder order : orders) {
            if (order.getEndDate() == null) continue;
            int days = RentalOrderService.normalizeEstimateDays(order.getReturnEstimateDays(), "退货时效", order.getPickupMethod());
            LocalDate planDate = order.getEndDate().plusDays(days);

            if (!isInScope(planDate, today, scopeStart, scopeEnd)) continue;

            boolean overdue = isShipOverdue(planDate, today);
            result.add(toItem(order, planDate, "COMPLETE", overdue));
        }
        fillAccessorySummary(result);
        fillDirectShipTarget(result);
        return result;
    }

    /** 判断是否在查询范围内（含逾期回溯：planDate < today 也出现在今日待办） */
    private boolean isInScope(LocalDate planDate, LocalDate today, LocalDate scopeStart, LocalDate scopeEnd) {
        if (planDate == null) return false;
        // 逾期未处理的订单始终出现在今日待办（scope=today）
        if (planDate.isBefore(today)) {
            return scopeStart.equals(today);
        }
        return !planDate.isBefore(scopeStart) && !planDate.isAfter(scopeEnd);
    }

    /** 寄出是否逾期：计划日当天 18:00 前未发货 */
    private boolean isShipOverdue(LocalDate planDate, LocalDate today) {
        if (planDate.isBefore(today)) return true;
        if (planDate.equals(today) && LocalTime.now().isAfter(SHIP_DEADLINE)) return true;
        return false;
    }

    /** 寄回是否逾期：planDate(=endDate+1) 日 16:00 前未处理 */
    private boolean isReturnOverdue(LocalDate planDate, LocalDate today) {
        if (planDate == null) return false;
        if (planDate.isBefore(today)) return true;
        if (planDate.equals(today) && LocalTime.now().isAfter(RETURN_DEADLINE)) return true;
        return false;
    }

    /**
     * 运营相关操作类型（在操作日志中展示）
     */
    private static final List<String> OPS_ACTIONS = asList(
            "发货", "确认归还（填退货单号）", "确认送达", "完成订单"
    );

    /**
     * 分页查询运营操作日志（按 createTime 倒序）
     * @param keyword 订单号搜索关键字
     */
    public Map<String, Object> getLogs(int current, int size, String keyword, String dateScope) {
        LambdaQueryWrapper<AuditLog> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(AuditLog::getDeleteStatus, false);
        wrapper.in(AuditLog::getAction, OPS_ACTIONS);
        wrapper.like(AuditLog::getTarget, "订单");
        if (keyword != null && !keyword.isEmpty()) {
            wrapper.like(AuditLog::getTarget, keyword);
        }
        // 时间范围筛选
        LocalDate today = LocalDate.now();
        if ("today".equals(dateScope)) {
            wrapper.ge(AuditLog::getCreateTime, today.atStartOfDay());
        } else if ("yesterday".equals(dateScope)) {
            LocalDate yesterday = today.minusDays(1);
            wrapper.ge(AuditLog::getCreateTime, yesterday.atStartOfDay());
            wrapper.lt(AuditLog::getCreateTime, today.atStartOfDay());
        } else if ("3days".equals(dateScope)) {
            wrapper.ge(AuditLog::getCreateTime, today.minusDays(2).atStartOfDay());
        }
        wrapper.orderByDesc(AuditLog::getCreateTime);

        Page<AuditLog> page = new Page<>(current, size);
        Page<AuditLog> result = auditLogRepository.selectPage(page, wrapper);

        // 提取所有订单号，批量查询订单信息
        Set<String> orderNos = result.getRecords().stream()
                .map(AuditLog::getTarget)
                .filter(t -> t != null && t.startsWith("订单 "))
                .map(t -> t.substring(3).trim())
                .filter(t -> !t.isEmpty())
                .collect(Collectors.toSet());

        Map<String, RentalOrder> orderMap = new HashMap<>();
        if (!orderNos.isEmpty()) {
            LambdaQueryWrapper<RentalOrder> ow = new LambdaQueryWrapper<>();
            ow.in(RentalOrder::getOrderNo, orderNos).eq(RentalOrder::getDeleteStatus, false);
            List<RentalOrder> orders = rentalOrderRepository.selectList(ow);
            orderMap = orders.stream().collect(Collectors.toMap(RentalOrder::getOrderNo, o -> o, (a, b) -> a));
        }

        // 数据权限：无全量权限时只保留自己可见订单的操作日志
        if (!com.dji.security.DataScope.canViewAllOrders()) {
            orderMap = orderMap.entrySet().stream()
                    .filter(e -> com.dji.security.DataScope.canViewOrder(e.getValue()))
                    .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        }

        List<OpsLogVO> records = new ArrayList<>();
        for (AuditLog log : result.getRecords()) {
            OpsLogVO vo = new OpsLogVO();
            vo.setLogId(log.getId());
            vo.setCreateTime(log.getCreateTime());
            vo.setOperatorName(log.getOperatorName());
            vo.setAction(log.getAction());
            vo.setDetail(log.getDetail());

            String orderNo = log.getTarget() != null && log.getTarget().startsWith("订单 ")
                    ? log.getTarget().substring(3).trim() : null;
            vo.setOrderNo(orderNo);

            if (orderNo != null && orderMap.containsKey(orderNo)) {
                RentalOrder o = orderMap.get(orderNo);
                vo.setOrderId(o.getId());
                vo.setEquipmentName(o.getEquipmentName());
                vo.setCustomerName(o.getCustomerName());
                vo.setCustomerMobile(o.getCustomerMobile());
                vo.setStartDate(o.getStartDate());
                vo.setEndDate(o.getEndDate());
                vo.setTrackingNoSend(o.getTrackingNoSend());
                vo.setTrackingNoReturn(o.getTrackingNoReturn());
                vo.setOrderCreateTime(o.getCreateTime());
                vo.setSendEstimateDays(o.getSendEstimateDays());
                vo.setReturnEstimateDays(o.getReturnEstimateDays());
                vo.setCreateUserName(getUserName(o.getCreateUser()));
                records.add(vo);
            } else if (!com.dji.security.DataScope.canViewAllOrders() && orderNo != null) {
                // 无全量权限且关联不到可见订单 → 跳过
                continue;
            } else {
                records.add(vo);
            }
        }

        Map<String, Object> map = new HashMap<>();
        map.put("records", records);
        map.put("total", result.getTotal());
        return map;
    }

    /**
     * 批量补随机配件摘要。
     * <p>刻意不放进 toItem：那是逐单调用的，在里面查库就是 N+1，
     * 一屏几十单会打出几十次往返。</p>
     */
    private void fillAccessorySummary(List<OpsPlanItemVO> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        List<Long> ids = items.stream()
                .map(OpsPlanItemVO::getId)
                .filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.toList());
        java.util.Map<Long, List<com.dji.entity.RentalOrderAccessory>> byOrder =
                orderAccessoryService.findByOrders(ids);
        for (OpsPlanItemVO item : items) {
            List<com.dji.entity.RentalOrderAccessory> lines =
                    byOrder.get(item.getId());
            if (lines == null || lines.isEmpty()) {
                continue;
            }
            item.setAccessorySummary(lines.stream()
                    .map(a -> a.getAccessoryName() + " x" + a.getQty())
                    .collect(java.util.stream.Collectors.joining("、")));
        }
    }

    /**
     * 批量补「直发给了谁」。
     * <p>和配件摘要同理：放进 toItem 就是 N+1，一屏几十单会打出几十次往返。</p>
     */
    private void fillDirectShipTarget(List<OpsPlanItemVO> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        List<Long> targetIds = items.stream()
                .map(OpsPlanItemVO::getDirectShipToOrderId)
                .filter(java.util.Objects::nonNull)
                .distinct()
                .collect(java.util.stream.Collectors.toList());
        if (targetIds.isEmpty()) {
            return;
        }
        java.util.Map<Long, RentalOrder> byId = rentalOrderRepository.selectList(
                        new LambdaQueryWrapper<RentalOrder>()
                                .eq(RentalOrder::getDeleteStatus, false)
                                .in(RentalOrder::getId, targetIds))
                .stream()
                .filter(com.dji.security.DataScope::canViewOrder)
                .collect(java.util.stream.Collectors.toMap(RentalOrder::getId, o -> o, (a, b) -> a));
        for (OpsPlanItemVO item : items) {
            RentalOrder target = byId.get(item.getDirectShipToOrderId());
            if (target != null) {
                item.setDirectShipToCustomerName(target.getCustomerName());
                item.setDirectShipToOrderNo(target.getOrderNo());
            }
        }
    }

    /**
     * 批量挂载已经落库的 PLANNED 直发关系。算法临时推荐或单纯相邻订单不会出现在这里。
     * 对计划两端继续应用订单数据范围；看不到任一端时不返回计划摘要，避免侧漏客户信息。
     */
    private void fillPlannedDirectShips(List<OpsPlanItemVO> items) {
        if (equipmentDirectShipPlanRepository == null || items == null || items.isEmpty()) return;
        List<Long> equipmentIds = items.stream().map(OpsPlanItemVO::getEquipmentId)
                .filter(Objects::nonNull).distinct().collect(Collectors.toList());
        if (equipmentIds.isEmpty()) return;
        List<EquipmentDirectShipPlan> plans = equipmentDirectShipPlanRepository
                .findPlannedByEquipmentIds(equipmentIds);
        if (plans == null || plans.isEmpty()) return;

        Set<Long> orderIds = plans.stream()
                .flatMap(p -> java.util.stream.Stream.of(p.getFromOrderId(), p.getToOrderId()))
                .filter(Objects::nonNull).collect(Collectors.toSet());
        LambdaQueryWrapper<RentalOrder> wrapper = new LambdaQueryWrapper<RentalOrder>()
                .eq(RentalOrder::getDeleteStatus, false).in(RentalOrder::getId, orderIds);
        com.dji.security.DataScope.applyOrderOwnerScope(wrapper);
        List<RentalOrder> visibleOrders = rentalOrderRepository.selectList(wrapper);
        List<RentalOrder> schedulingOrders = rentalOrderRepository.selectList(new LambdaQueryWrapper<RentalOrder>()
                .eq(RentalOrder::getDeleteStatus, false)
                .in(RentalOrder::getEquipmentId, equipmentIds)
                .in(RentalOrder::getStatus, com.dji.common.OrderStatusRules.scheduleOccupyingStatuses()));
        applyPlannedDirectShips(items, plans, visibleOrders, schedulingOrders);
    }

    static void applyPlannedDirectShips(List<OpsPlanItemVO> items,
                                        List<EquipmentDirectShipPlan> plans,
                                        List<RentalOrder> visibleOrders) {
        applyPlannedDirectShips(items, plans, visibleOrders, visibleOrders);
    }

    static void applyPlannedDirectShips(List<OpsPlanItemVO> items,
                                        List<EquipmentDirectShipPlan> plans,
                                        List<RentalOrder> visibleOrders,
                                        List<RentalOrder> schedulingOrders) {
        if (items == null || plans == null || visibleOrders == null) return;
        Map<Long, RentalOrder> byId = visibleOrders.stream()
                .filter(Objects::nonNull).filter(order -> order.getId() != null)
                .collect(Collectors.toMap(RentalOrder::getId, value -> value, (a, b) -> a));
        Map<Long, PlannedDirectShipVO> outgoingByOrderId = new HashMap<>();
        Map<Long, PlannedDirectShipVO> incomingByOrderId = new HashMap<>();
        for (EquipmentDirectShipPlan plan : plans) {
            if (plan == null || !EquipmentDirectShipPlanService.PLANNED.equals(plan.getStatus())
                    || Boolean.TRUE.equals(plan.getDeleteStatus())) continue;
            RentalOrder from = byId.get(plan.getFromOrderId());
            RentalOrder to = byId.get(plan.getToOrderId());
            if (from == null || to == null) continue;
            if (plan.getEquipmentId() == null
                    || !Objects.equals(plan.getEquipmentId(), from.getEquipmentId())
                    || !Objects.equals(plan.getEquipmentId(), to.getEquipmentId())
                    || !DirectShipHandoffPolicy.isGreenPlannedHandoff(plan, from, to)
                    || DirectShipHandoffPolicy.hasInterveningOccupancy(from, to, schedulingOrders)) continue;
            PlannedDirectShipVO value = new PlannedDirectShipVO();
            value.setPlanId(plan.getId());
            value.setFromOrderId(from.getId());
            value.setFromOrderNo(from.getOrderNo());
            value.setFromCustomerName(from.getCustomerName());
            value.setToOrderId(to.getId());
            value.setToOrderNo(to.getOrderNo());
            value.setToCustomerName(to.getCustomerName());
            value.setMinTransportDays(plan.getMinTransportDays());
            outgoingByOrderId.put(from.getId(), value);
            incomingByOrderId.put(to.getId(), value);
        }
        items.forEach(item -> {
            PlannedDirectShipVO outgoing = outgoingByOrderId.get(item.getId());
            PlannedDirectShipVO incoming = incomingByOrderId.get(item.getId());
            item.setPlannedOutgoingDirectShip(outgoing);
            item.setPlannedIncomingDirectShip(incoming);
            // Kept for callers that have not migrated; outgoing wins deterministically and never overwrites
            // an incoming edge in the new directional fields.
            item.setPlannedDirectShip(outgoing != null ? outgoing : incoming);
        });
    }

    OpsPlanItemVO toItem(RentalOrder order, LocalDate planDate, String planType, boolean overdue) {
        OpsPlanItemVO vo = new OpsPlanItemVO();
        vo.setId(order.getId());
        vo.setOrderNo(order.getOrderNo());
        vo.setEquipmentId(order.getEquipmentId());
        vo.setEquipmentName(order.getEquipmentName());
        vo.setEquipmentSn(order.getEquipmentSn());
        vo.setSourceShopName(order.getSourceShopName());
        // 运营计划与订单/分账使用同一笔订单快照，方便执行环节核对结算归属。
        vo.setPlatformName(order.getPlatformName());
        vo.setPlatformMerchantName(order.getPlatformMerchantName());
        vo.setDepositPlatformName(order.getDepositPlatformName());
        vo.setDepositPlatformMerchantName(order.getDepositPlatformMerchantName());
        com.dji.entity.Equipment equipment = order.getEquipmentId() != null ? equipmentRepository.selectById(order.getEquipmentId()) : null;
        if (equipment != null) {
            vo.setCurrentHolderType(equipment.getCurrentHolderType());
            vo.setCurrentHolderUserId(equipment.getCurrentHolderUserId());
            vo.setCurrentHolderName(equipment.getCurrentHolderName());
        }
        vo.setCustomerName(order.getCustomerName());
        vo.setCustomerMobile(order.getCustomerMobile());
        vo.setCustomerAddress(order.getCustomerAddress());
        vo.setStartDate(order.getStartDate());
        vo.setEndDate(order.getEndDate());
        vo.setStatus(order.getStatus());
        vo.setTrackingNoSend(order.getTrackingNoSend());
        vo.setTrackingNoReturn(order.getTrackingNoReturn());
        vo.setTotalRentalFee(order.getTotalRentalFee());
        vo.setSendCost(order.getSendCost());
        vo.setAccessoryFee(order.getAccessoryFee());
        // 免押金额优先取设备分类里配置的"押金价格"（可能在下单之后改过），取不到再回退订单自带的押金金额；
        // 口径跟前端 OrderList.vue 的 resolveDepositAmount 保持一致，否则运营计划这边预填的金额会跟租赁订单页对不上
        BigDecimal categoryDepositPrice = null;
        if (equipment != null && equipment.getCategoryId() != null) {
            com.dji.entity.Category category = categoryRepository.selectById(equipment.getCategoryId());
            categoryDepositPrice = category != null ? category.getDepositPrice() : null;
        }
        vo.setDepositAmount(categoryDepositPrice != null ? categoryDepositPrice : order.getDepositAmount());
        vo.setDepositType(order.getDepositType());
        vo.setDepositStatus(order.getDepositStatus());
        vo.setRentalDays(order.getRentalDays());
        vo.setPlanDate(planDate);
        vo.setOverdue(overdue);
        vo.setPlanType(planType);
        vo.setCreateUserName(getUserName(order.getCreateUser()));
        vo.setCreateTime(order.getCreateTime());
        vo.setSendEstimateDays(order.getSendEstimateDays());
        vo.setReturnEstimateDays(order.getReturnEstimateDays());
        vo.setPickupMethod(order.getPickupMethod());
        vo.setNiuniuDepositNo(order.getNiuniuDepositNo());
        vo.setNiuniuAccountId(order.getNiuniuAccountId());
        vo.setNiuniuAccountName(order.getNiuniuAccountName());
        vo.setNiuniuSnapshotId(order.getNiuniuSnapshotId());
        vo.setDirectShipToOrderId(order.getDirectShipToOrderId());
        vo.setDirectShipAt(order.getDirectShipAt());
        vo.setSendVoucher(order.getSendVoucher());
        vo.setReceiveVoucher(order.getReceiveVoucher());
        if ("DELIVER".equals(planType)) {
            vo.setTrackSignedHint(logisticsAutoAdvanceService.isSignedHint(order.getId()));
        } else if ("COMPLETE".equals(planType)) {
            vo.setTrackSignedHint(logisticsAutoAdvanceService.isReturnSignedHint(order.getId()));
        }
        return vo;
    }

    private String getUserName(Long userId) {
        if (userId == null) return null;
        User user = userRepository.selectById(userId);
        if (user == null) return String.valueOf(userId);
        return user.getName() != null ? user.getName() : user.getUsername();
    }
}
