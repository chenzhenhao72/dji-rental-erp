package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.common.EquipmentStatusRules;
import com.dji.common.OrderStatusRules;
import com.dji.entity.Category;
import com.dji.entity.DepositPlatform;
import com.dji.entity.Equipment;
import com.dji.entity.EquipmentDirectShipPlan;
import com.dji.entity.RentalOrder;
import com.dji.repository.CategoryRepository;
import com.dji.repository.DepositPlatformRepository;
import com.dji.repository.EquipmentRepository;
import com.dji.repository.EquipmentDirectShipPlanRepository;
import com.dji.repository.RentalOrderRepository;
import com.dji.security.DataScope;
import com.dji.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 设备档期总览 + 空置/综合定价建议。
 * <p>占用口径与可用性检查一致：发货准备期 + 租赁期 + 退货期；
 * COMPLETED 仅退货期占档；CANCELLED 不占档。</p>
 */
@Service
@RequiredArgsConstructor
public class EquipmentScheduleBoardService {

    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final int LAST_MINUTE_WITHIN_DAYS = 3;
    /** 一年回本：按年约 150 个「实际租出日」摊采购价（约 41% 利用率，不是天天满租） */
    private static final int TARGET_RENTED_DAYS_PER_YEAR = 150;
    /** 典型一单租期（天），用于把单次运费摊到日 */
    private static final int TYPICAL_ORDER_DAYS = 2;
    /** 无历史快递时的默认店铺侧运费（往返粗估） */
    private static final BigDecimal DEFAULT_SEND_COST = new BigDecimal("28");
    /** 闲鱼软件服务费默认费率（与 Platform 初始化一致） */
    private static final BigDecimal DEFAULT_PLATFORM_FEE_RATE = new BigDecimal("0.016");
    /** 牛牛免押服务费默认费率（与 DepositPlatform 初始化一致） */
    private static final BigDecimal DEFAULT_DEPOSIT_FEE_RATE = new BigDecimal("0.016");
    /** 相对挂牌价，再空最多降这么多（防止砸价） */
    private static final BigDecimal MAX_LIST_DISCOUNT = new BigDecimal("0.10");
    /** 相对挂牌价最高溢价 */
    private static final BigDecimal MAX_PREMIUM_RATIO = new BigDecimal("1.15");
    /** 供需最空时，只走到「挂牌→软保本」路径的一部分，避免一刀切贴底 */
    private static final double DISCOUNT_STRENGTH = 0.55;
    /** 无采购价时相对挂牌的最低保留比例 */
    private static final BigDecimal FALLBACK_MIN_RATIO = new BigDecimal("0.90");
    /** 套餐建议档：全部由算法从挂牌套餐价 × 供需系数，并托一年回本线算出 */
    private static final int[] PACKAGE_DAYS = {3, 7, 14, 30};

    private final EquipmentRepository equipmentRepository;
    private final CategoryRepository categoryRepository;
    private final RentalOrderRepository orderRepository;
    private final CategoryService categoryService;
    @Autowired(required = false)
    private EquipmentDirectShipPlanRepository directShipPlanRepository;
    @Autowired(required = false)
    private ScheduleOptimizationService scheduleOptimizationService;
    @Autowired(required = false)
    private DepositPlatformRepository depositPlatformRepository;

    /** 档期矩阵：按设备 × 日期 */
    public Map<String, Object> getScheduleOverview(LocalDate startDate, LocalDate endDate,
                                                   Long categoryId, String keyword) {
        if (startDate == null || endDate == null || endDate.isBefore(startDate)) {
            throw new IllegalArgumentException("日期范围无效");
        }
        long span = endDate.toEpochDay() - startDate.toEpochDay() + 1;
        if (span > 62) {
            throw new IllegalArgumentException("查询跨度不能超过 62 天");
        }

        List<Equipment> equipmentList = loadEquipment(categoryId, keyword);
        List<LocalDate> dates = buildDateList(startDate, endDate);
        Map<Long, List<RentalOrder>> ordersByEq = loadOrdersByEquipment(equipmentList, startDate, endDate);
        Map<Long, List<EquipmentDirectShipPlan>> plansByEq = loadDirectShipPlans(equipmentList);
        Map<Long, List<RentalOrder>> futureByEq = loadAllFutureOrders(equipmentList);
        ordersByEq = mergeOrdersByEquipment(ordersByEq, loadExecutedDirectShipOrders(equipmentList, startDate, endDate));
        Map<Long, String> depositPlatformCodes = resolveDepositPlatformCodes(ordersByEq);
        Set<Long> equipmentIds = equipmentList.stream().map(Equipment::getId).collect(Collectors.toSet());
        Map<Long, Map<String, Object>> optimizationByEq = scheduleOptimizationService == null
                ? Collections.emptyMap() : scheduleOptimizationService.pendingByEquipment(equipmentIds);

        List<Map<String, Object>> rows = new ArrayList<>();
        int occupiedCells = 0;
        int vacantCells = 0;
        int conflictRows = 0;
        // 一张订单会横跨多天，明细若挂在每个日格上会被重复十几遍，
        // 因此按 orderId 汇总一份，日格只留 orderId，由前端点开时按需取。
        Map<Long, Map<String, Object>> orderDetails = new LinkedHashMap<>();

        for (Equipment eq : equipmentList) {
            List<RentalOrder> orders = ordersByEq.getOrDefault(eq.getId(), Collections.<RentalOrder>emptyList());
            List<Map<String, Object>> dayCells = new ArrayList<>();
            boolean hasConflict = false;
            int vacant = 0;
            int occupied = 0;
            int rented = 0;

            for (LocalDate day : dates) {
                if (orders.stream().anyMatch(o -> !"CANCELLED".equals(o.getStatus()) && !"PENDING".equals(o.getStatus())
                        && o.getStartDate() != null && o.getEndDate() != null
                        && !day.isBefore(o.getStartDate()) && !day.isAfter(o.getEndDate()))) rented++;
                DayCell cell = resolveDay(eq, orders, plansByEq.getOrDefault(eq.getId(), Collections.emptyList()), day);
                Map<String, Object> cellMap = new LinkedHashMap<>();
                cellMap.put("date", day.format(DAY_FMT));
                cellMap.put("state", cell.state);
                // 占用态始终可见；订单明细（含金额、单号）仅本人可见范围内才返回（对齐 DataScope）
                if (cell.order != null && DataScope.canViewOrder(cell.order)) {
                    cellMap.put("orderId", cell.orderId);
                    cellMap.put("orderNo", cell.orderNo);
                    cellMap.put("status", cell.orderStatus);
                    cellMap.put("customerName", cell.customerName);
                    orderDetails.computeIfAbsent(cell.orderId, ignored -> buildOrderDetail(cell.order, depositPlatformCodes));
                }
                if (cell.conflict) {
                    cellMap.put("conflict", true);
                    hasConflict = true;
                }
                dayCells.add(cellMap);

                if ("VACANT".equals(cell.state)) {
                    vacant++;
                    vacantCells++;
                } else if (!"MAINTENANCE".equals(cell.state) && !"BROKEN".equals(cell.state)) {
                    occupied++;
                    occupiedCells++;
                }
            }

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("equipmentId", eq.getId());
            row.put("sn", eq.getSn());
            row.put("name", eq.getName());
            row.put("categoryId", eq.getCategoryId());
            row.put("categoryName", eq.getCategoryName());
            row.put("status", eq.getStatus());
            row.put("vacantDays", vacant);
            row.put("occupiedDays", occupied);
            row.put("rentalDays", rented);
            List<RentalOrder> futureOrders = futureByEq.getOrDefault(eq.getId(), Collections.emptyList());
            row.put("allFutureIdle", futureOrders.isEmpty());
            row.put("nextRentalDate", futureOrders.stream().filter(o -> o.getStartDate()!=null && o.getEndDate()!=null
                    && !o.getEndDate().isBefore(startDate)).map(RentalOrder::getStartDate).min(LocalDate::compareTo)
                    .map(d -> d.format(DAY_FMT)).orElse(null));
            row.put("nextDispatchDate", futureOrders.stream().filter(o -> "CONFIRMED".equals(o.getStatus()) && o.getSendTime()==null)
                    .map(o -> o.getStartDate().minusDays(o.getSendEstimateDays()==null?0:Math.max(0,o.getSendEstimateDays())))
                    .min(LocalDate::compareTo).map(d -> d.format(DAY_FMT)).orElse(null));
            row.put("hasConflict", hasConflict);
            Map<String, Object> optimization = optimizationByEq.get(eq.getId());
            if (optimization != null) {
                row.put("optimizationId", optimization.get("id"));
                row.put("optimizationType", optimization.get("type"));
                row.put("optimizationOrderId", optimization.get("orderId"));
                row.put("optimizationCount", optimization.get("count"));
            }
            row.put("days", dayCells);
            rows.add(row);
            if (hasConflict) conflictRows++;
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("equipmentCount", equipmentList.size());
        summary.put("conflictRows", conflictRows);
        summary.put("optimizationCount", optimizationByEq.size());
        if (scheduleOptimizationService != null) {
            Map<String, Object> scanStatus = scheduleOptimizationService.scanStatus();
            summary.put("optimizationStale", scanStatus.get("detectionStale"));
            summary.put("lastOptimizationDetectedAt", scanStatus.get("lastDetectedAt"));
        }
        summary.put("occupiedCells", occupiedCells);
        summary.put("vacantCells", vacantCells);
        int rentable = occupiedCells + vacantCells;
        summary.put("occupancyRate", rentable == 0 ? BigDecimal.ZERO
                : BigDecimal.valueOf(occupiedCells * 100.0 / rentable).setScale(1, RoundingMode.HALF_UP));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("startDate", startDate.format(DAY_FMT));
        result.put("endDate", endDate.format(DAY_FMT));
        result.put("dates", dates.stream().map(d -> d.format(DAY_FMT)).collect(Collectors.toList()));
        result.put("summary", summary);
        result.put("rows", rows);
        // key 为订单ID的字符串形式，前端用 orderDetails[cell.orderId] 取
        result.put("orderDetails", orderDetails);
        return result;
    }

    /** Single-equipment timeline for workflow dialogs. It uses the same resolver as the board. */
    public List<Map<String, Object>> getEquipmentTimeline(Long equipmentId, LocalDate startDate, LocalDate endDate) {
        if (equipmentId == null || startDate == null || endDate == null || endDate.isBefore(startDate)) {
            throw new IllegalArgumentException("排期日期范围无效");
        }
        if (endDate.toEpochDay() - startDate.toEpochDay() + 1 > 62) {
            throw new IllegalArgumentException("排期日期范围不能超过 62 天");
        }
        Equipment equipment = equipmentRepository.selectById(equipmentId);
        if (equipment == null || Boolean.TRUE.equals(equipment.getDeleteStatus())) {
            throw new IllegalArgumentException("设备不存在或已删除");
        }
        List<Equipment> one = Collections.singletonList(equipment);
        List<RentalOrder> orders = loadOrdersByEquipment(one, startDate, endDate)
                .getOrDefault(equipmentId, Collections.<RentalOrder>emptyList());
        orders = mergeOrdersByEquipment(Collections.singletonMap(equipmentId, orders),
                loadExecutedDirectShipOrders(one, startDate, endDate)).getOrDefault(equipmentId, Collections.<RentalOrder>emptyList());
        List<EquipmentDirectShipPlan> plans = loadDirectShipPlans(one)
                .getOrDefault(equipmentId, Collections.<EquipmentDirectShipPlan>emptyList());
        List<Map<String, Object>> result = new ArrayList<>();
        for (LocalDate date : buildDateList(startDate, endDate)) {
            DayCell cell = resolveDay(equipment, orders, plans, date);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("date", date.format(DAY_FMT));
            row.put("state", cell.state);
            row.put("conflict", cell.conflict);
            if (cell.order != null && DataScope.canViewOrder(cell.order)) {
                row.put("orderId", cell.orderId);
                row.put("orderNo", cell.orderNo);
            }
            result.add(row);
        }
        return result;
    }

    /** 空置率 + 周末溢价 / 临期降价建议 */
    public Map<String, Object> getVacancyInsights(Integer horizonDays, Long categoryId) {
        int days = horizonDays == null ? 14 : horizonDays;
        if (days != 14 && days != 30) {
            days = 14;
        }
        LocalDate startDate = LocalDate.now();
        LocalDate endDate = startDate.plusDays(days - 1L);

        List<Equipment> equipmentList = loadEquipment(categoryId, null);
        // loadEquipment 已排除禁用设备；报废机仍不参与空置与定价建议。
        equipmentList = equipmentList.stream()
                .filter(e -> !"BROKEN".equals(e.getStatus()))
                .collect(Collectors.toList());

        List<LocalDate> dates = buildDateList(startDate, endDate);
        Map<Long, List<RentalOrder>> ordersByEq = loadOrdersByEquipment(equipmentList, startDate, endDate);
        ordersByEq = mergeOrdersByEquipment(ordersByEq, loadExecutedDirectShipOrders(equipmentList, startDate, endDate));

        List<Map<String, Object>> equipmentInsights = new ArrayList<>();
        Map<Long, CategoryAgg> categoryAggMap = new LinkedHashMap<>();
        List<Map<String, Object>> suggestions = new ArrayList<>();

        for (Equipment eq : equipmentList) {
            List<RentalOrder> orders = ordersByEq.getOrDefault(eq.getId(), Collections.<RentalOrder>emptyList());
            List<String> states = new ArrayList<>();
            for (LocalDate day : dates) {
                states.add(resolveDay(eq, orders, day).state);
            }

            StreakInfo streak = calcVacantStreak(states);
            BigDecimal vacantRate = BigDecimal.ZERO;
            int rentable = streak.vacant + streak.occupied;
            if (rentable > 0) {
                vacantRate = BigDecimal.valueOf(streak.vacant * 100.0 / rentable).setScale(1, RoundingMode.HALF_UP);
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("equipmentId", eq.getId());
            item.put("sn", eq.getSn());
            item.put("name", eq.getName());
            item.put("categoryId", eq.getCategoryId());
            item.put("categoryName", eq.getCategoryName());
            item.put("status", eq.getStatus());
            item.put("vacantDays", streak.vacant);
            item.put("occupiedDays", streak.occupied);
            item.put("vacantRate", vacantRate);
            item.put("maxVacantStreak", streak.maxStreak);
            item.put("currentVacantStreak", streak.currentStreak);
            item.put("nextVacantStart", streak.nextVacantStart == null ? null
                    : dates.get(streak.nextVacantStart).format(DAY_FMT));
            item.put("nextVacantLength", streak.nextVacantLength);
            equipmentInsights.add(item);

            Long cid = eq.getCategoryId();
            if (cid != null) {
                CategoryAgg agg = categoryAggMap.computeIfAbsent(cid, id -> {
                    CategoryAgg a = new CategoryAgg();
                    a.categoryId = id;
                    a.categoryName = eq.getCategoryName();
                    return a;
                });
                agg.equipmentCount++;
                if (!"MAINTENANCE".equals(eq.getStatus())) {
                    agg.rentableCount++;
                }
                // 购买方仅用于档案展示，排机看板的设备成本统计仍只读取 price。
                if (eq.getPrice() != null && eq.getPrice().compareTo(BigDecimal.ZERO) > 0) {
                    agg.purchaseSum = agg.purchaseSum.add(eq.getPrice());
                    agg.purchaseCount++;
                }
                agg.vacantDays += streak.vacant;
                agg.occupiedDays += streak.occupied;
                agg.maxVacantStreak = Math.max(agg.maxVacantStreak, streak.maxStreak);
                if (streak.currentStreak > agg.maxCurrentStreak) {
                    agg.maxCurrentStreak = streak.currentStreak;
                }
                // 临期空档：按机型累计，取最早空档作为定价参考
                if (!"MAINTENANCE".equals(eq.getStatus())
                        && streak.nextVacantStart != null
                        && streak.nextVacantStart < LAST_MINUTE_WITHIN_DAYS
                        && streak.nextVacantLength >= 1) {
                    agg.lastMinuteFreeCount++;
                    if (agg.lastMinuteStartIdx == null
                            || streak.nextVacantStart < agg.lastMinuteStartIdx
                            || (streak.nextVacantStart.equals(agg.lastMinuteStartIdx)
                            && streak.nextVacantLength > agg.lastMinuteGapDays)) {
                        agg.lastMinuteStartIdx = streak.nextVacantStart;
                        agg.lastMinuteGapDays = streak.nextVacantLength;
                    }
                }
            }
        }

        // 每机型一条：成本保本线 + 供需连续插值
        boolean canViewPrice = canViewPricing();
        Map<Long, Category> categoryEntityMap = loadCategoryEntityMap(categoryAggMap.keySet());
        for (Map.Entry<Long, CategoryAgg> entry : categoryAggMap.entrySet()) {
            Long cid = entry.getKey();
            CategoryAgg agg = entry.getValue();
            List<Equipment> catEqs = equipmentList.stream()
                    .filter(e -> Objects.equals(cid, e.getCategoryId()))
                    .filter(e -> !"MAINTENANCE".equals(e.getStatus()))
                    .collect(Collectors.toList());

            int weekendFree = 0;
            LocalDate weekendSat = null;
            LocalDate weekendSun = null;
            for (LocalDate day : dates) {
                if (day.getDayOfWeek() != DayOfWeek.SATURDAY) continue;
                LocalDate sunday = day.plusDays(1);
                if (sunday.isAfter(endDate)) continue;
                int free = 0;
                for (Equipment eq : catEqs) {
                    List<RentalOrder> orders = ordersByEq.getOrDefault(eq.getId(), Collections.<RentalOrder>emptyList());
                    if ("VACANT".equals(resolveDay(eq, orders, day).state)
                            && "VACANT".equals(resolveDay(eq, orders, sunday).state)) {
                        free++;
                    }
                }
                if (free > 0) {
                    weekendFree = free;
                    weekendSat = day;
                    weekendSun = sunday;
                    break;
                }
            }

            BigDecimal avgSendCost = avgSendCost(catEqs, ordersByEq);
            Map<String, Object> sug = buildIntegratedPricingAdvice(
                    agg, categoryEntityMap.get(cid), days, weekendFree, weekendSat, weekendSun,
                    avgSendCost, canViewPrice);
            if (sug != null) {
                suggestions.add(sug);
            }
        }

        suggestions.sort(Comparator
                .comparing((Map<String, Object> m) -> (Integer) m.getOrDefault("priority", 9))
                .thenComparing(m -> -((Number) m.getOrDefault("absAdjustPct", 0)).doubleValue())
                .thenComparing(m -> String.valueOf(m.getOrDefault("categoryName", ""))));

        List<Map<String, Object>> categories = categoryAggMap.values().stream().map(agg -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("categoryId", agg.categoryId);
            m.put("categoryName", agg.categoryName);
            m.put("equipmentCount", agg.equipmentCount);
            m.put("vacantDays", agg.vacantDays);
            m.put("occupiedDays", agg.occupiedDays);
            int rentable = agg.vacantDays + agg.occupiedDays;
            m.put("vacantRate", rentable == 0 ? BigDecimal.ZERO
                    : BigDecimal.valueOf(agg.vacantDays * 100.0 / rentable).setScale(1, RoundingMode.HALF_UP));
            m.put("maxVacantStreak", agg.maxVacantStreak);
            m.put("maxCurrentStreak", agg.maxCurrentStreak);
            return m;
        }).sorted(Comparator.comparing((Map<String, Object> m) -> (BigDecimal) m.get("vacantRate")).reversed())
                .collect(Collectors.toList());

        equipmentInsights.sort(Comparator
                .comparing((Map<String, Object> m) -> (BigDecimal) m.get("vacantRate")).reversed()
                .thenComparing(m -> -((Integer) m.getOrDefault("currentVacantStreak", 0))));

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("horizonDays", days);
        summary.put("equipmentCount", equipmentList.size());
        summary.put("categoryCount", categories.size());
        summary.put("suggestionCount", suggestions.size());
        summary.put("algorithm", "cost-payback-v3");
        summary.put("balanceVacantRate", 45);
        summary.put("adjustRange", "一年回本保本线 ~ 挂牌+15%，空档最多降10%");
        summary.put("priceVisible", canViewPrice);
        summary.put("targetRentedDaysPerYear", TARGET_RENTED_DAYS_PER_YEAR);
        summary.put("maxListDiscount", MAX_LIST_DISCOUNT);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("startDate", startDate.format(DAY_FMT));
        result.put("endDate", endDate.format(DAY_FMT));
        result.put("summary", summary);
        result.put("categories", categories);
        result.put("equipment", equipmentInsights);
        result.put("suggestions", suggestions);
        return result;
    }

    /**
     * 一年回本 + 供需综合定价（每机型一条）：
     * <ol>
     *   <li>保本日租：采购价按年 150 个租出日摊销 + 单均运费/典型租期 + 闲鱼/牛牛费率倒挤毛租金</li>
     *   <li>软保本 = max(一年回本线, 挂牌×90%)，再空最多相对挂牌降 10%</li>
     *   <li>供需指数 ∈ [-1,1]，降价侧只走到软保本路径的 55%，避免砸到底</li>
     * </ol>
     */
    private Map<String, Object> buildIntegratedPricingAdvice(CategoryAgg agg, Category category, int horizonDays,
                                                            int weekendFree, LocalDate weekendSat, LocalDate weekendSun,
                                                            BigDecimal avgSendCost, boolean canViewPrice) {
        int rentableDays = agg.vacantDays + agg.occupiedDays;
        if (agg.equipmentCount <= 0) {
            return null;
        }
        int eqCount = agg.rentableCount > 0 ? agg.rentableCount : 0;

        BigDecimal vacantRate = rentableDays == 0 ? BigDecimal.ZERO
                : BigDecimal.valueOf(agg.vacantDays * 100.0 / rentableDays).setScale(1, RoundingMode.HALF_UP);
        double vr = vacantRate.doubleValue();
        List<String> reasons = new ArrayList<>();

        if (eqCount == 0 || rentableDays == 0) {
            reasons.add("当前无可租设备或窗口内无有效档期格");
            Map<String, Object> sug = baseSuggestionShell(agg, vacantRate, weekendFree, "HOLD", "暂无定价参考", 5, 0, reasons);
            sug.put("priceMissing", true);
            sug.put("priceVisible", false);
            sug.put("message", "暂无定价参考：" + String.join("；", reasons));
            return sug;
        }

        Map<String, Object> price2 = categoryService.calcPrice(agg.categoryId, 2);
        BigDecimal baseTotal2 = (BigDecimal) price2.getOrDefault("baseTotal", BigDecimal.ZERO);
        BigDecimal baseDaily = (BigDecimal) price2.getOrDefault("baseDaily", BigDecimal.ZERO);
        boolean priceMissing = baseTotal2 == null || baseTotal2.compareTo(BigDecimal.ZERO) <= 0;
        if (priceMissing || baseDaily == null || baseDaily.compareTo(BigDecimal.ZERO) <= 0) {
            reasons.add(String.format("窗口空置率 %s%%", vacantRate));
            if (agg.maxCurrentStreak >= 5) {
                reasons.add(String.format("当前最长连续空置 %d 天", agg.maxCurrentStreak));
            }
            Map<String, Object> sug = baseSuggestionShell(agg, vacantRate, weekendFree, "HOLD", "未配置基准价", 5, 0, reasons);
            sug.put("tags", java.util.Arrays.asList("未配置基准价"));
            sug.put("priceMissing", true);
            sug.put("priceVisible", false);
            sug.put("message", "机型未配置基准价，无法核算建议日租。" + String.join("；", reasons));
            return sug;
        }

        CostFloor cost = resolveCostFloor(agg, category, baseDaily, avgSendCost);
        BigDecimal paybackFloor = cost.minAcceptable;
        BigDecimal softFloor = baseDaily.multiply(BigDecimal.ONE.subtract(MAX_LIST_DISCOUNT))
                .setScale(2, RoundingMode.HALF_UP);
        if (paybackFloor.compareTo(softFloor) > 0) {
            softFloor = paybackFloor;
        }
        BigDecimal maxAcceptable = baseDaily.multiply(MAX_PREMIUM_RATIO).setScale(2, RoundingMode.HALF_UP);
        if (paybackFloor.compareTo(maxAcceptable) > 0) {
            maxAcceptable = paybackFloor.multiply(new BigDecimal("1.03")).setScale(2, RoundingMode.HALF_UP);
        }

        reasons.add(String.format("窗口空置率 %s%%", vacantRate));
        if (cost.hasAssetCost) {
            reasons.add(String.format(
                    "一年回本：%s均价 ¥%s ÷ %d 租出日 = 日需净收 ¥%s；+运费摊 ¥%s；倒挤闲鱼%s+牛牛%s 后保本日租 ¥%s",
                    cost.assetLabel, cost.assetCost, TARGET_RENTED_DAYS_PER_YEAR,
                    cost.recoveryPerDay, cost.sendPerDay,
                    pctLabel(DEFAULT_PLATFORM_FEE_RATE), pctLabel(DEFAULT_DEPOSIT_FEE_RATE),
                    paybackFloor));
        } else {
            reasons.add(String.format("无采购/换新价，软保本按挂牌×%s 为 ¥%s",
                    pctLabel(FALLBACK_MIN_RATIO), softFloor));
        }
        if (softFloor.compareTo(paybackFloor) > 0) {
            reasons.add(String.format("空档促销上限：挂牌最多降 %s → 软保本 ¥%s",
                    pctLabel(MAX_LIST_DISCOUNT), softFloor));
        }

        double vacantPressure = clamp((45.0 - vr) / 70.0, -1.0, 1.0);
        double soonPressure = 0;
        if (agg.lastMinuteFreeCount > 0 && agg.lastMinuteStartIdx != null) {
            double soonRatio = (double) agg.lastMinuteFreeCount / eqCount;
            soonPressure = -0.22 * soonRatio;
            if (agg.lastMinuteStartIdx == 0) soonPressure -= 0.08;
            else if (agg.lastMinuteStartIdx == 1) soonPressure -= 0.04;
            reasons.add(String.format("%d/%d 台可在 %d 天内起租",
                    agg.lastMinuteFreeCount, eqCount, LAST_MINUTE_WITHIN_DAYS));
        }
        double streakPressure = 0;
        if (agg.maxCurrentStreak >= 7) {
            streakPressure = -0.12;
            reasons.add(String.format("当前最长连续空置 %d 天", agg.maxCurrentStreak));
        } else if (agg.maxCurrentStreak >= 5) {
            streakPressure = -0.06;
            reasons.add(String.format("当前最长连续空置 %d 天", agg.maxCurrentStreak));
        }
        double weekendBoost = 0;
        if (weekendFree > 0 && weekendSat != null) {
            double weekendRatio = (double) weekendFree / eqCount;
            if (vr < 55) {
                weekendBoost = 0.10 + 0.12 * weekendRatio;
                reasons.add(String.format("周末 %s～%s 有 %d 台空闲",
                        weekendSat.format(DAY_FMT), weekendSun.format(DAY_FMT), weekendFree));
            } else {
                reasons.add(String.format("周末有 %d 台空，但整体偏空不做溢价", weekendFree));
            }
        }

        double demandIndex = clamp(
                0.55 * vacantPressure + soonPressure + streakPressure + weekendBoost,
                -1.0, 1.0);

        BigDecimal suggestDaily;
        boolean belowPayback = baseDaily.compareTo(paybackFloor) < 0;
        if (belowPayback && demandIndex > 0) {
            // 档期偏紧且挂牌低于回本：可小幅提到回本线
            suggestDaily = paybackFloor.min(maxAcceptable);
            reasons.add("挂牌日租低于一年回本线且档期偏紧，建议提到保本附近");
        } else if (belowPayback) {
            // 偏空时不强行涨价（市场接受不了），维持挂牌并提示回本压力
            suggestDaily = baseDaily;
            reasons.add(String.format("挂牌日租 ¥%s 低于一年回本线 ¥%s，偏空不宜涨价，优先促销周转",
                    baseDaily, paybackFloor));
        } else if (demandIndex <= 0) {
            BigDecimal span = baseDaily.subtract(softFloor);
            double t = Math.abs(demandIndex) * DISCOUNT_STRENGTH;
            suggestDaily = baseDaily.subtract(span.multiply(BigDecimal.valueOf(t)))
                    .setScale(2, RoundingMode.HALF_UP);
        } else {
            BigDecimal span = maxAcceptable.subtract(baseDaily);
            suggestDaily = baseDaily.add(span.multiply(BigDecimal.valueOf(demandIndex)))
                    .setScale(2, RoundingMode.HALF_UP);
        }
        // 偏空时允许略低于回本线做周转，但不低于 softFloor；偏紧时不低于回本线
        if (demandIndex > 0) {
            suggestDaily = suggestDaily.max(paybackFloor);
        } else {
            suggestDaily = suggestDaily.max(softFloor.min(baseDaily));
        }
        suggestDaily = suggestDaily.min(maxAcceptable);
        suggestDaily = suggestDaily.multiply(BigDecimal.TEN).setScale(0, RoundingMode.HALF_UP)
                .divide(BigDecimal.TEN, 1, RoundingMode.HALF_UP)
                .setScale(2, RoundingMode.HALF_UP);

        BigDecimal suggestTotal2 = suggestDaily.multiply(BigDecimal.valueOf(2)).setScale(2, RoundingMode.HALF_UP);
        int adjustPct = baseDaily.compareTo(BigDecimal.ZERO) == 0 ? 0
                : suggestDaily.subtract(baseDaily)
                .multiply(BigDecimal.valueOf(100))
                .divide(baseDaily, 0, RoundingMode.HALF_UP)
                .intValue();
        if (Math.abs(adjustPct) <= 1) {
            adjustPct = 0;
            suggestDaily = baseDaily;
            suggestTotal2 = baseTotal2;
        }

        BigDecimal netDaily = suggestDaily
                .multiply(BigDecimal.ONE.subtract(cost.feeRateSum))
                .subtract(cost.sendPerDay)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal paybackYears = null;
        if (cost.hasAssetCost && netDaily.compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal daysNeeded = cost.assetCost.divide(netDaily, 1, RoundingMode.HALF_UP);
            paybackYears = daysNeeded.divide(BigDecimal.valueOf(TARGET_RENTED_DAYS_PER_YEAR), 2, RoundingMode.HALF_UP);
            reasons.add(String.format("按建议价估算：日净贡献约 ¥%s，约 %s 个租出日回本（按年 %d 租出日 ≈ %s 年）",
                    netDaily, daysNeeded.toPlainString(), TARGET_RENTED_DAYS_PER_YEAR, paybackYears.toPlainString()));
        }
        reasons.add(String.format("供需指数 %.2f（降价强度×%.0f%%）→ 软保本 ¥%s / 上限 ¥%s",
                demandIndex, DISCOUNT_STRENGTH * 100, softFloor, maxAcceptable));

        String type;
        String action;
        int priority;
        if (adjustPct <= -8) {
            type = "DISCOUNT";
            action = "促销清库存";
            priority = 1;
        } else if (adjustPct < -2) {
            type = "SOFT_DISCOUNT";
            action = "适度降价";
            priority = 2;
        } else if (adjustPct <= 2) {
            type = "HOLD";
            action = "维持基准价";
            priority = 4;
            adjustPct = 0;
        } else if (adjustPct < 10) {
            type = "SOFT_PREMIUM";
            action = "适度提价";
            priority = 3;
        } else {
            type = "PREMIUM";
            action = "紧俏提价";
            priority = 2;
        }

        List<String> tags = new ArrayList<>();
        tags.add(action);
        if (cost.hasAssetCost) tags.add("一年回本");
        if (agg.lastMinuteFreeCount > 0 && adjustPct < 0) tags.add("临期出清");
        if (weekendFree > 0 && adjustPct > 0 && vr < 55) tags.add("周末可溢价");
        if (agg.maxCurrentStreak >= 5 && adjustPct < 0) tags.add("连续空置");

        String pctText = adjustPct == 0 ? "持平"
                : (adjustPct > 0 ? "+" + adjustPct + "%" : adjustPct + "%");

        Map<String, Object> sug = baseSuggestionShell(agg, vacantRate, weekendFree, type, action, priority, adjustPct, reasons);
        sug.put("tags", tags);
        sug.put("title", action);
        sug.put("equipmentCount", eqCount);
        sug.put("priceMissing", false);
        sug.put("priceVisible", canViewPrice);
        sug.put("demandIndex", BigDecimal.valueOf(demandIndex).setScale(2, RoundingMode.HALF_UP));
        sug.put("costFloor", paybackFloor);
        sug.put("softFloor", softFloor);
        sug.put("dailyCost", cost.dailyCost);
        sug.put("assetCost", cost.assetCost);
        sug.put("assetLabel", cost.assetLabel);
        sug.put("sendPerDay", cost.sendPerDay);
        sug.put("feeRateSum", cost.feeRateSum);
        sug.put("netDaily", netDaily);
        sug.put("paybackYears", paybackYears);
        sug.put("maxPrice", maxAcceptable);

        if (canViewPrice) {
            sug.put("baseDaily", baseDaily);
            sug.put("suggestDaily", suggestDaily);
            sug.put("baseTotal", baseTotal2);
            sug.put("suggestTotal", suggestTotal2);
            sug.put("refDays", 2);
            List<Map<String, Object>> tierPrices = buildTierPrices(
                    agg.categoryId, suggestDaily, baseDaily, cost, paybackFloor);
            sug.put("tierPrices", tierPrices);
            sug.put("message", String.format("%s：建议日租 ¥%s（挂牌 ¥%s，%s，一年回本线 ¥%s）。%s",
                    action, suggestDaily, baseDaily, pctText, paybackFloor, String.join("；", reasons)));
            List<Map<String, Object>> prices = new ArrayList<>();
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("label", "两日参考");
            p.put("suggestTotal", suggestTotal2);
            p.put("baseTotal", baseTotal2);
            p.put("suggestDaily", suggestDaily);
            p.put("baseDaily", baseDaily);
            prices.add(p);
            sug.put("prices", prices);
        } else {
            sug.put("message", String.format("%s（调幅 %s）。%s", action, pctText, String.join("；", reasons)));
        }
        return sug;
    }

    /**
     * 套餐建议以「机型挂牌套餐价」为市价锚点（你们已配的 3/7/14/30 天价即市场参考），
     * 再用供需系数做温和微调；长租灵敏度更低，且绝不使用「日回本线×天数」强行抬价。
     */
    private List<Map<String, Object>> buildTierPrices(Long categoryId, BigDecimal suggestDaily,
                                                      BigDecimal refBaseDaily, CostFloor cost,
                                                      BigDecimal paybackFloorDaily) {
        List<Map<String, Object>> tiers = new ArrayList<>();
        if (categoryId == null || suggestDaily == null || refBaseDaily == null
                || refBaseDaily.compareTo(BigDecimal.ZERO) <= 0) {
            return tiers;
        }
        BigDecimal demandFactor = suggestDaily.divide(refBaseDaily, 6, RoundingMode.HALF_UP);
        BigDecimal send = cost.sendPerDay.multiply(BigDecimal.valueOf(TYPICAL_ORDER_DAYS));
        BigDecimal keepRate = BigDecimal.ONE.subtract(cost.feeRateSum);
        if (keepRate.compareTo(new BigDecimal("0.5")) < 0) {
            keepRate = new BigDecimal("0.5");
        }

        for (int days : PACKAGE_DAYS) {
            Map<String, Object> priced = categoryService.calcPrice(categoryId, days);
            BigDecimal baseTotal = (BigDecimal) priced.getOrDefault("baseTotal", BigDecimal.ZERO);
            BigDecimal baseDaily = (BigDecimal) priced.getOrDefault("baseDaily", BigDecimal.ZERO);
            Map<String, Object> tier = new LinkedHashMap<>();
            tier.put("days", days);
            tier.put("label", days + "天");
            if (baseTotal == null || baseTotal.compareTo(BigDecimal.ZERO) <= 0) {
                tier.put("configured", false);
                tier.put("baseTotal", null);
                tier.put("suggestTotal", null);
                tier.put("baseDaily", null);
                tier.put("suggestDaily", null);
                tier.put("adjustPct", 0);
                tiers.add(tier);
                continue;
            }

            // 长租更贴挂牌市价：3天跟全日租系数，30天只保留约 25% 的调价幅度
            double sensitivity = packageSensitivity(days);
            BigDecimal blended = BigDecimal.ONE.add(
                    demandFactor.subtract(BigDecimal.ONE).multiply(BigDecimal.valueOf(sensitivity)));
            BigDecimal suggestTotal = baseTotal.multiply(blended).setScale(2, RoundingMode.HALF_UP);

            // 相对挂牌套餐：最多降 8%、最多涨 8%（长租市价锚，不做暴涨暴跌）
            BigDecimal minByList = baseTotal.multiply(new BigDecimal("0.92")).setScale(2, RoundingMode.HALF_UP);
            BigDecimal maxByList = baseTotal.multiply(new BigDecimal("1.08")).setScale(2, RoundingMode.HALF_UP);
            if (suggestTotal.compareTo(minByList) < 0) suggestTotal = minByList;
            if (suggestTotal.compareTo(maxByList) > 0) suggestTotal = maxByList;
            suggestTotal = suggestTotal.setScale(0, RoundingMode.HALF_UP).setScale(2, RoundingMode.HALF_UP);

            BigDecimal suggestDailyD = suggestTotal.divide(BigDecimal.valueOf(days), 2, RoundingMode.HALF_UP);

            // 参考：该租期摊运费后的回本日租（仅提示，不强制抬到 floor×天数）
            BigDecimal sendPerDayD = send.divide(BigDecimal.valueOf(days), 4, RoundingMode.HALF_UP);
            BigDecimal refFloorDaily = cost.hasAssetCost
                    ? cost.recoveryPerDay.add(sendPerDayD).divide(keepRate, 2, RoundingMode.HALF_UP)
                    : paybackFloorDaily;
            // 长租允许折后日租低于短租回本线（行业套餐惯例），按天数放宽
            BigDecimal relaxedFloor = refFloorDaily.multiply(BigDecimal.valueOf(packageFloorRelax(days)))
                    .setScale(2, RoundingMode.HALF_UP);
            boolean belowRelaxed = suggestDailyD.compareTo(relaxedFloor) < 0;

            int tierAdj = suggestTotal.subtract(baseTotal)
                    .multiply(BigDecimal.valueOf(100))
                    .divide(baseTotal, 0, RoundingMode.HALF_UP)
                    .intValue();

            tier.put("configured", true);
            tier.put("baseTotal", baseTotal);
            tier.put("suggestTotal", suggestTotal);
            tier.put("baseDaily", baseDaily);
            tier.put("suggestDaily", suggestDailyD);
            tier.put("relaxedFloorDaily", relaxedFloor);
            tier.put("belowCostHint", belowRelaxed);
            tier.put("adjustPct", tierAdj);
            tiers.add(tier);
        }
        return tiers;
    }

    /** 套餐对供需调价的灵敏度：租期越长越贴挂牌市价 */
    private static double packageSensitivity(int days) {
        if (days <= 3) return 1.0;
        if (days <= 7) return 0.55;
        if (days <= 14) return 0.35;
        return 0.22;
    }

    /** 长租折后日租相对短租回本线的放宽系数 */
    private static double packageFloorRelax(int days) {
        if (days <= 3) return 0.95;
        if (days <= 7) return 0.75;
        if (days <= 14) return 0.55;
        return 0.40;
    }

    /**
     * 一年回本日租：
     * R × (1 − 闲鱼费率 − 牛牛费率) − 运费/典型租期 ≥ 采购价 / 年目标租出日
     * ⇒ R ≥ (采购摊销 + 日均运费) / (1 − 费率合计)
     */
    private CostFloor resolveCostFloor(CategoryAgg agg, Category category, BigDecimal baseDaily, BigDecimal avgSendCost) {
        CostFloor c = new CostFloor();
        c.feeRateSum = DEFAULT_PLATFORM_FEE_RATE.add(DEFAULT_DEPOSIT_FEE_RATE);
        BigDecimal send = (avgSendCost != null && avgSendCost.compareTo(BigDecimal.ZERO) > 0)
                ? avgSendCost : DEFAULT_SEND_COST;
        c.sendPerDay = send.divide(BigDecimal.valueOf(TYPICAL_ORDER_DAYS), 2, RoundingMode.HALF_UP);

        BigDecimal asset = null;
        String label = null;
        if (agg.purchaseCount > 0 && agg.purchaseSum.compareTo(BigDecimal.ZERO) > 0) {
            asset = agg.purchaseSum.divide(BigDecimal.valueOf(agg.purchaseCount), 2, RoundingMode.HALF_UP);
            label = "采购";
        } else if (category != null && category.getExchangePrice() != null
                && category.getExchangePrice().compareTo(BigDecimal.ZERO) > 0) {
            asset = category.getExchangePrice();
            label = "换新";
        }

        if (asset != null) {
            c.hasAssetCost = true;
            c.assetCost = asset;
            c.assetLabel = label;
            c.recoveryPerDay = asset.divide(BigDecimal.valueOf(TARGET_RENTED_DAYS_PER_YEAR), 2, RoundingMode.HALF_UP);
            c.variableDaily = c.sendPerDay;
            c.dailyCost = c.recoveryPerDay.add(c.sendPerDay);
            BigDecimal keepRate = BigDecimal.ONE.subtract(c.feeRateSum);
            if (keepRate.compareTo(new BigDecimal("0.5")) < 0) {
                keepRate = new BigDecimal("0.5");
            }
            c.minAcceptable = c.dailyCost.divide(keepRate, 2, RoundingMode.HALF_UP);
        } else {
            c.hasAssetCost = false;
            c.assetCost = null;
            c.assetLabel = null;
            c.recoveryPerDay = BigDecimal.ZERO;
            c.variableDaily = c.sendPerDay;
            c.dailyCost = c.sendPerDay;
            c.minAcceptable = baseDaily.multiply(FALLBACK_MIN_RATIO).setScale(2, RoundingMode.HALF_UP);
            BigDecimal keepRate = BigDecimal.ONE.subtract(c.feeRateSum);
            if (keepRate.compareTo(new BigDecimal("0.5")) < 0) {
                keepRate = new BigDecimal("0.5");
            }
            BigDecimal sendFloor = c.sendPerDay.divide(keepRate, 2, RoundingMode.HALF_UP);
            if (c.minAcceptable.compareTo(sendFloor) < 0) {
                c.minAcceptable = sendFloor;
            }
        }
        return c;
    }

    private Map<Long, Category> loadCategoryEntityMap(Set<Long> ids) {
        if (ids == null || ids.isEmpty()) return Collections.emptyMap();
        List<Category> list = categoryRepository.selectBatchIds(ids);
        if (list == null || list.isEmpty()) return Collections.emptyMap();
        Map<Long, Category> map = new HashMap<>();
        for (Category c : list) {
            map.put(c.getId(), c);
        }
        return map;
    }

    private BigDecimal avgSendCost(List<Equipment> catEqs, Map<Long, List<RentalOrder>> ordersByEq) {
        BigDecimal sum = BigDecimal.ZERO;
        int n = 0;
        for (Equipment eq : catEqs) {
            List<RentalOrder> orders = ordersByEq.getOrDefault(eq.getId(), Collections.<RentalOrder>emptyList());
            for (RentalOrder o : orders) {
                if (o.getSendCost() != null && o.getSendCost().compareTo(BigDecimal.ZERO) > 0) {
                    sum = sum.add(o.getSendCost());
                    n++;
                }
            }
        }
        if (n == 0) return null;
        return sum.divide(BigDecimal.valueOf(n), 2, RoundingMode.HALF_UP);
    }

    private static String pctLabel(BigDecimal rate) {
        if (rate == null) return "0%";
        return rate.multiply(BigDecimal.valueOf(100)).setScale(0, RoundingMode.HALF_UP).toPlainString() + "%";
    }

    private Map<String, Object> baseSuggestionShell(CategoryAgg agg, BigDecimal vacantRate, int weekendFree,
                                                    String type, String action, int priority, int adjustPct,
                                                    List<String> reasons) {
        Map<String, Object> sug = new LinkedHashMap<>();
        sug.put("type", type);
        sug.put("priority", priority);
        sug.put("action", action);
        sug.put("title", action);
        sug.put("tags", Collections.singletonList(action));
        sug.put("categoryId", agg.categoryId);
        sug.put("categoryName", agg.categoryName);
        sug.put("equipmentCount", agg.rentableCount > 0 ? agg.rentableCount : agg.equipmentCount);
        sug.put("vacantRate", vacantRate);
        sug.put("adjustPct", adjustPct);
        sug.put("absAdjustPct", Math.abs(adjustPct));
        sug.put("reasons", reasons);
        sug.put("weekendFree", weekendFree);
        sug.put("lastMinuteFreeCount", agg.lastMinuteFreeCount);
        sug.put("maxCurrentStreak", agg.maxCurrentStreak);
        return sug;
    }

    /** 与 /api/category/calc-price 对齐：需订单列表权限才返回具体金额 */
    private boolean canViewPricing() {
        return SecurityUtils.isAdmin() || SecurityUtils.hasPermission("rental-order:list");
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }

    /**
     * 历史表现：自起算日至今，占用含发货+租期+退货（区间并集去重），其余为真正闲置。
     */
    public Map<String, Object> getHistoryPerformance(Long categoryId, String keyword) {
        LocalDate today = LocalDate.now();
        List<Equipment> equipmentList = loadEquipment(categoryId, keyword);

        LocalDate minStatStart = today;
        Map<Long, LocalDate> statStarts = new HashMap<>();
        for (Equipment eq : equipmentList) {
            LocalDate start = resolveStatStart(eq);
            if (start != null) {
                if (start.isAfter(today)) {
                    start = today;
                }
                statStarts.put(eq.getId(), start);
                if (start.isBefore(minStatStart)) {
                    minStatStart = start;
                }
            }
        }

        Map<Long, List<RentalOrder>> ordersByEq = loadOrdersByEquipment(equipmentList, minStatStart, today);
        ordersByEq = mergeOrdersByEquipment(ordersByEq, loadExecutedDirectShipOrders(equipmentList, minStatStart, today));

        List<Map<String, Object>> rows = new ArrayList<>();
        BigDecimal sumOccupy = BigDecimal.ZERO;
        BigDecimal sumIdle = BigDecimal.ZERO;
        int counted = 0;

        for (Equipment eq : equipmentList) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("equipmentId", eq.getId());
            row.put("sn", eq.getSn());
            row.put("name", eq.getName());
            row.put("categoryId", eq.getCategoryId());
            row.put("categoryName", eq.getCategoryName());
            row.put("status", eq.getStatus());
            row.put("activateDate", eq.getActivateDate() == null ? null : eq.getActivateDate().format(DAY_FMT));
            row.put("purchaseDate", eq.getPurchaseDate() == null ? null : eq.getPurchaseDate().format(DAY_FMT));

            LocalDate statStart = statStarts.get(eq.getId());
            if (statStart == null) {
                row.put("statStart", null);
                row.put("statEnd", today.format(DAY_FMT));
                row.put("totalDays", 0);
                row.put("occupiedDays", 0);
                row.put("idleDays", 0);
                row.put("occupyRate", BigDecimal.ZERO);
                row.put("idleRate", BigDecimal.ZERO);
                row.put("orderCount", 0);
                rows.add(row);
                continue;
            }

            long totalDays = today.toEpochDay() - statStart.toEpochDay() + 1;
            if (totalDays < 1) totalDays = 1;

            List<RentalOrder> orders = ordersByEq.getOrDefault(eq.getId(), Collections.<RentalOrder>emptyList());
            List<DateRange> ranges = new ArrayList<>();
            int orderCount = 0;
            for (RentalOrder order : orders) {
                if (order.getStartDate() == null || order.getEndDate() == null) continue;
                DateRange expanded = expandOrderRange(order);
                DateRange clipped = clipRange(expanded, statStart, today);
                if (clipped == null) continue;
                ranges.add(clipped);
                orderCount++;
            }
            Map<Long, RentalOrder> orderById = orders.stream()
                    .filter(order -> order != null && order.getId() != null)
                    .collect(Collectors.toMap(RentalOrder::getId, order -> order, (first, ignored) -> first));
            for (RentalOrder from : orders) {
                if (from == null || from.getDirectShipToOrderId() == null) continue;
                RentalOrder to = orderById.get(from.getDirectShipToOrderId());
                if (!DirectShipHandoffPolicy.isExecutedDirectShipLink(from, to)) continue;
                DateRange gap = clipRange(new DateRange(from.getEndDate().plusDays(1), to.getStartDate().minusDays(1)),
                        statStart, today);
                if (gap != null) ranges.add(gap);
            }
            int occupiedDays = sumMergedDays(ranges);
            if (occupiedDays > totalDays) occupiedDays = (int) totalDays;
            int idleDays = (int) totalDays - occupiedDays;

            BigDecimal occupyRate = BigDecimal.valueOf(occupiedDays * 100.0 / totalDays)
                    .setScale(1, RoundingMode.HALF_UP);
            BigDecimal idleRate = BigDecimal.valueOf(idleDays * 100.0 / totalDays)
                    .setScale(1, RoundingMode.HALF_UP);

            row.put("statStart", statStart.format(DAY_FMT));
            row.put("statEnd", today.format(DAY_FMT));
            row.put("totalDays", (int) totalDays);
            row.put("occupiedDays", occupiedDays);
            row.put("idleDays", idleDays);
            row.put("occupyRate", occupyRate);
            row.put("idleRate", idleRate);
            row.put("orderCount", orderCount);
            rows.add(row);

            sumOccupy = sumOccupy.add(occupyRate);
            sumIdle = sumIdle.add(idleRate);
            counted++;
        }

        rows.sort(Comparator
                .comparing((Map<String, Object> m) -> (BigDecimal) m.getOrDefault("idleRate", BigDecimal.ZERO))
                .reversed()
                .thenComparing(m -> String.valueOf(m.getOrDefault("sn", ""))));

        // 顾客按机型下单、机型内随机发机 → 运营建议按分类汇总，不按单台 SN
        List<Map<String, Object>> categories = buildHistoryCategoryInsights(rows);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("equipmentCount", equipmentList.size());
        summary.put("categoryCount", categories.size());
        summary.put("avgOccupyRate", counted == 0 ? BigDecimal.ZERO
                : sumOccupy.divide(BigDecimal.valueOf(counted), 1, RoundingMode.HALF_UP));
        summary.put("avgIdleRate", counted == 0 ? BigDecimal.ZERO
                : sumIdle.divide(BigDecimal.valueOf(counted), 1, RoundingMode.HALF_UP));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("summary", summary);
        result.put("categories", categories);
        result.put("equipment", rows);
        return result;
    }

    /**
     * 历史表现按机型池汇总：占用/闲置按「设备天」加权，建议只出在分类上。
     */
    private List<Map<String, Object>> buildHistoryCategoryInsights(List<Map<String, Object>> equipmentRows) {
        Map<Long, HistoryCatAgg> map = new LinkedHashMap<>();
        for (Map<String, Object> row : equipmentRows) {
            Long cid = row.get("categoryId") instanceof Number
                    ? ((Number) row.get("categoryId")).longValue() : null;
            if (cid == null) {
                continue;
            }
            HistoryCatAgg agg = map.computeIfAbsent(cid, id -> {
                HistoryCatAgg a = new HistoryCatAgg();
                a.categoryId = id;
                a.categoryName = String.valueOf(row.getOrDefault("categoryName", "未分类"));
                return a;
            });
            agg.equipmentCount++;
            int totalDays = ((Number) row.getOrDefault("totalDays", 0)).intValue();
            int occupiedDays = ((Number) row.getOrDefault("occupiedDays", 0)).intValue();
            int idleDays = ((Number) row.getOrDefault("idleDays", 0)).intValue();
            int orderCount = ((Number) row.getOrDefault("orderCount", 0)).intValue();
            agg.totalDays += totalDays;
            agg.occupiedDays += occupiedDays;
            agg.idleDays += idleDays;
            agg.orderCount += orderCount;
            if (totalDays > 0) {
                agg.withStatCount++;
                if (totalDays > agg.maxTotalDays) {
                    agg.maxTotalDays = totalDays;
                }
            }
        }

        List<Map<String, Object>> list = new ArrayList<>();
        for (HistoryCatAgg agg : map.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("categoryId", agg.categoryId);
            m.put("categoryName", agg.categoryName);
            m.put("equipmentCount", agg.equipmentCount);
            m.put("orderCount", agg.orderCount);
            m.put("totalDays", agg.totalDays);
            m.put("occupiedDays", agg.occupiedDays);
            m.put("idleDays", agg.idleDays);

            BigDecimal occupyRate = BigDecimal.ZERO;
            BigDecimal idleRate = BigDecimal.ZERO;
            if (agg.totalDays > 0) {
                occupyRate = BigDecimal.valueOf(agg.occupiedDays * 100.0 / agg.totalDays)
                        .setScale(1, RoundingMode.HALF_UP);
                idleRate = BigDecimal.valueOf(agg.idleDays * 100.0 / agg.totalDays)
                        .setScale(1, RoundingMode.HALF_UP);
            }
            m.put("occupyRate", occupyRate);
            m.put("idleRate", idleRate);
            m.put("avgStatDays", agg.withStatCount == 0 ? 0
                    : Math.round(agg.totalDays * 1.0 / agg.withStatCount));

            String suggestion;
            String level;
            if (agg.withStatCount == 0 || agg.maxTotalDays < 30) {
                suggestion = "样本不足";
                level = "info";
            } else if (idleRate.compareTo(new BigDecimal("60")) >= 0) {
                suggestion = "机型整体偏空，建议促销/推广该分类";
                level = "warning";
            } else if (occupyRate.compareTo(new BigDecimal("70")) >= 0) {
                suggestion = "机型周转好，可适当提价";
                level = "success";
            } else {
                suggestion = "机型表现正常";
                level = "normal";
            }
            m.put("suggestion", suggestion);
            m.put("suggestionLevel", level);
            list.add(m);
        }

        list.sort(Comparator
                .comparing((Map<String, Object> m) -> (BigDecimal) m.getOrDefault("idleRate", BigDecimal.ZERO))
                .reversed()
                .thenComparing(m -> String.valueOf(m.getOrDefault("categoryName", ""))));
        return list;
    }

    private static class HistoryCatAgg {
        Long categoryId;
        String categoryName;
        int equipmentCount;
        int withStatCount;
        int totalDays;
        int occupiedDays;
        int idleDays;
        int orderCount;
        int maxTotalDays;
    }

    // ── helpers ──

    private LocalDate resolveStatStart(Equipment eq) {
        if (eq.getActivateDate() != null) return eq.getActivateDate();
        if (eq.getPurchaseDate() != null) return eq.getPurchaseDate();
        if (eq.getCreateTime() != null) return eq.getCreateTime().toLocalDate();
        return null;
    }

    private DateRange expandOrderRange(RentalOrder order) {
        int sendDays = order.getSendEstimateDays() != null ? order.getSendEstimateDays() : 0;
        int returnDays = order.getReturnEstimateDays() != null ? order.getReturnEstimateDays() : 0;
        LocalDate start = order.getStartDate().minusDays(sendDays);
        LocalDate end = order.getEndDate().plusDays(returnDays);
        return new DateRange(start, end);
    }

    private DateRange clipRange(DateRange range, LocalDate winStart, LocalDate winEnd) {
        LocalDate start = range.start.isBefore(winStart) ? winStart : range.start;
        LocalDate end = range.end.isAfter(winEnd) ? winEnd : range.end;
        if (start.isAfter(end)) return null;
        return new DateRange(start, end);
    }

    /** 闭区间并集：相邻/重叠日只计一次 */
    private int sumMergedDays(List<DateRange> ranges) {
        if (ranges.isEmpty()) return 0;
        List<DateRange> sorted = new ArrayList<>(ranges);
        sorted.sort(Comparator.comparing(r -> r.start));
        LocalDate curStart = sorted.get(0).start;
        LocalDate curEnd = sorted.get(0).end;
        int total = 0;
        for (int i = 1; i < sorted.size(); i++) {
            DateRange next = sorted.get(i);
            // next.start <= curEnd + 1 → 合并（含同一天衔接）
            if (!next.start.isAfter(curEnd.plusDays(1))) {
                if (next.end.isAfter(curEnd)) {
                    curEnd = next.end;
                }
            } else {
                total += (int) (curEnd.toEpochDay() - curStart.toEpochDay() + 1);
                curStart = next.start;
                curEnd = next.end;
            }
        }
        total += (int) (curEnd.toEpochDay() - curStart.toEpochDay() + 1);
        return total;
    }

    private static class DateRange {
        final LocalDate start;
        final LocalDate end;
        DateRange(LocalDate start, LocalDate end) {
            this.start = start;
            this.end = end;
        }
    }
    private List<Equipment> loadEquipment(Long categoryId, String keyword) {
        LambdaQueryWrapper<Equipment> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Equipment::getDeleteStatus, false)
                .ne(Equipment::getStatus, EquipmentStatusRules.DISABLED)
                .ne(Equipment::getStatus, EquipmentStatusRules.SOLD);
        if (categoryId != null) {
            wrapper.eq(Equipment::getCategoryId, categoryId);
        }
        if (keyword != null && !keyword.trim().isEmpty()) {
            String kw = keyword.trim();
            wrapper.and(w -> w.like(Equipment::getSn, kw).or().like(Equipment::getName, kw));
        }
        wrapper.orderByAsc(Equipment::getCategoryId).orderByAsc(Equipment::getSn);
        List<Equipment> list = equipmentRepository.selectList(wrapper).stream()
                .filter(e -> EquipmentStatusRules.isScheduleVisible(e.getStatus()))
                .collect(Collectors.toList());
        fillCategoryNames(list);
        return list;
    }

    private void fillCategoryNames(List<Equipment> list) {
        if (list.isEmpty()) return;
        List<Category> categories = categoryRepository.selectList(null);
        Map<Long, String> map = categories.stream()
                .collect(Collectors.toMap(Category::getId, Category::getName, (a, b) -> a));
        list.forEach(e -> e.setCategoryName(map.get(e.getCategoryId())));
    }

    private Map<Long, List<RentalOrder>> loadOrdersByEquipment(List<Equipment> equipmentList,
                                                               LocalDate startDate, LocalDate endDate) {
        if (equipmentList.isEmpty()) return Collections.emptyMap();
        Set<Long> ids = equipmentList.stream().map(Equipment::getId).collect(Collectors.toSet());
        // 放宽查询窗口，覆盖发货/退货缓冲
        LocalDate queryStart = startDate.minusDays(14);
        LocalDate queryEnd = endDate.plusDays(14);
        LambdaQueryWrapper<RentalOrder> wrapper = new LambdaQueryWrapper<>();
        wrapper.in(RentalOrder::getEquipmentId, ids)
                // 看板保留已完成历史，同时与全局规则一致排除待确认和已取消订单。
                .notIn(RentalOrder::getStatus, OrderStatusRules.CANCELLED, OrderStatusRules.PENDING)
                .eq(RentalOrder::getDeleteStatus, false)
                .le(RentalOrder::getStartDate, queryEnd)
                .ge(RentalOrder::getEndDate, queryStart);
        List<RentalOrder> orders = orderRepository.selectList(wrapper);
        return orders.stream()
                .filter(o -> o != null && !OrderStatusRules.PENDING.equals(o.getStatus())
                        && !OrderStatusRules.CANCELLED.equals(o.getStatus())
                        && !Boolean.TRUE.equals(o.getDeleteStatus()))
                .collect(Collectors.groupingBy(RentalOrder::getEquipmentId));
    }

    /**
     * Executed direct shipments are physical custody links. Their endpoints must remain
     * available to board/history views even when one endpoint is outside the normal window
     * or has already transitioned to COMPLETED.
     */
    private Map<Long, List<RentalOrder>> loadExecutedDirectShipOrders(List<Equipment> equipmentList,
                                                                       LocalDate windowStart, LocalDate windowEnd) {
        if (equipmentList == null || equipmentList.isEmpty() || windowStart == null || windowEnd == null) {
            return Collections.emptyMap();
        }
        List<Long> equipmentIds = equipmentList.stream().map(Equipment::getId).collect(Collectors.toList());
        List<RentalOrder> sourceRows = orderRepository.selectList(new LambdaQueryWrapper<RentalOrder>()
                .in(RentalOrder::getEquipmentId, equipmentIds)
                .eq(RentalOrder::getDeleteStatus, false)
                .notIn(RentalOrder::getStatus, OrderStatusRules.CANCELLED, OrderStatusRules.PENDING)
                .lt(RentalOrder::getEndDate, windowEnd)
                .apply("EXISTS (SELECT 1 FROM rental_order direct_target WHERE direct_target.id = "
                        + "rental_order.direct_ship_to_order_id AND direct_target.start_date > {0})", windowStart)
                .isNotNull(RentalOrder::getDirectShipToOrderId));
        if (sourceRows == null || sourceRows.isEmpty()) return Collections.emptyMap();
        Map<Long, RentalOrder> sourcesByTargetId = sourceRows.stream()
                .filter(source -> source != null && source.getId() != null && source.getDirectShipToOrderId() != null)
                .filter(source -> !Boolean.TRUE.equals(source.getDeleteStatus())
                        && !OrderStatusRules.CANCELLED.equals(source.getStatus())
                        && !OrderStatusRules.PENDING.equals(source.getStatus()))
                .filter(source -> equipmentIds.contains(source.getEquipmentId()))
                .filter(source -> source.getEndDate() != null && source.getEndDate().isBefore(windowEnd))
                .collect(Collectors.toMap(RentalOrder::getDirectShipToOrderId, source -> source, (first, ignored) -> first));
        if (sourcesByTargetId.isEmpty()) return Collections.emptyMap();
        List<RentalOrder> targetRows = orderRepository.selectList(new LambdaQueryWrapper<RentalOrder>()
                .in(RentalOrder::getId, sourcesByTargetId.keySet())
                .eq(RentalOrder::getDeleteStatus, false)
                .notIn(RentalOrder::getStatus, OrderStatusRules.CANCELLED, OrderStatusRules.PENDING)
                .gt(RentalOrder::getStartDate, windowStart));
        if (targetRows == null || targetRows.isEmpty()) return Collections.emptyMap();
        Map<Long, RentalOrder> targetsById = targetRows.stream()
                .filter(Objects::nonNull).filter(target -> target.getId() != null)
                .collect(Collectors.toMap(RentalOrder::getId, target -> target, (first, ignored) -> first));
        Map<Long, List<RentalOrder>> result = new LinkedHashMap<>();
        for (RentalOrder from : sourcesByTargetId.values()) {
            RentalOrder to = targetsById.get(from.getDirectShipToOrderId());
            if (to == null || to.getStartDate() == null || !to.getStartDate().isAfter(windowStart)) continue;
            if (!DirectShipHandoffPolicy.isExecutedDirectShipLink(from, to)) continue;
            result.computeIfAbsent(from.getEquipmentId(), ignored -> new ArrayList<>()).add(from);
            result.computeIfAbsent(to.getEquipmentId(), ignored -> new ArrayList<>()).add(to);
        }
        return result;
    }

    private Map<Long, List<RentalOrder>> mergeOrdersByEquipment(Map<Long, List<RentalOrder>> base,
                                                                 Map<Long, List<RentalOrder>> additional) {
        if (additional == null || additional.isEmpty()) return base;
        Map<Long, List<RentalOrder>> result = new LinkedHashMap<>();
        if (base != null) base.forEach((equipmentId, orders) -> result.put(equipmentId, new ArrayList<>(orders)));
        additional.forEach((equipmentId, orders) -> {
            Map<Long, RentalOrder> byId = new LinkedHashMap<>();
            result.getOrDefault(equipmentId, Collections.<RentalOrder>emptyList()).forEach(order -> {
                if (order != null && order.getId() != null) byId.put(order.getId(), order);
            });
            for (RentalOrder order : orders) {
                if (order != null && order.getId() != null) byId.putIfAbsent(order.getId(), order);
            }
            result.put(equipmentId, new ArrayList<>(byId.values()));
        });
        return result;
    }

    private Map<Long,List<RentalOrder>> loadAllFutureOrders(List<Equipment> equipment) {
        if(equipment.isEmpty())return Collections.emptyMap();
        LocalDate today=LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
        List<RentalOrder> rows=orderRepository.selectList(new LambdaQueryWrapper<RentalOrder>()
                .in(RentalOrder::getEquipmentId,equipment.stream().map(Equipment::getId).collect(Collectors.toList()))
                .eq(RentalOrder::getDeleteStatus,false)
                .in(RentalOrder::getStatus, OrderStatusRules.scheduleOccupyingStatuses()));
        return rows.stream().filter(o -> o != null && OrderStatusRules.occupiesSchedule(o.getStatus()))
                .filter(o->o.getStartDate()!=null && o.getEndDate()!=null)
                .filter(o->!o.getEndDate().plusDays(o.getReturnEstimateDays()==null?0:Math.max(0,o.getReturnEstimateDays())).isBefore(today)
                        || "SHIPPED".equals(o.getStatus()) || "DELIVERED".equals(o.getStatus()) || "RETURNING".equals(o.getStatus()))
                .collect(Collectors.groupingBy(RentalOrder::getEquipmentId));
    }

    private List<LocalDate> buildDateList(LocalDate start, LocalDate end) {
        List<LocalDate> dates = new ArrayList<>();
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            dates.add(d);
        }
        return dates;
    }

    private DayCell resolveDay(Equipment eq, List<RentalOrder> orders, LocalDate day) {
        return resolveDay(eq, orders, Collections.emptyList(), day);
    }

    private DayCell resolveDay(Equipment eq, List<RentalOrder> orders,
                               List<EquipmentDirectShipPlan> plans, LocalDate day) {
        if ("MAINTENANCE".equals(eq.getStatus())) {
            return DayCell.of("MAINTENANCE");
        }
        if ("BROKEN".equals(eq.getStatus())) {
            return DayCell.of("BROKEN");
        }

        DayCell executed = executedHandoffCell(orders, day);
        if (executed != null) return executed;

        List<DayCell> hits = new ArrayList<>();
        for (RentalOrder order : orders) {
            DayCell hit = matchOrderDay(order, day);
            if (hit != null) hits.add(hit);
        }
        if (hits.isEmpty()) {
            return DayCell.of("VACANT");
        }
        if (hits.size() > 1) {
            DayCell planned = plannedHandoff(hits, plans);
            if (planned != null) return planned;
            // 同一天被多单占用 → 冲突
            DayCell first = preferRent(hits);
            first.conflict = true;
            first.state = "OVERLAP".equals(first.state) ? first.state : first.state;
            // 标记为 OVERLAP 更醒目
            DayCell conflict = DayCell.copy(first);
            conflict.state = "OVERLAP";
            conflict.conflict = true;
            return conflict;
        }
        return hits.get(0);
    }

    private DayCell plannedHandoff(List<DayCell> hits, List<EquipmentDirectShipPlan> plans) {
        if (hits.size() != 2 || plans == null || plans.isEmpty()) return null;
        DayCell first = hits.get(0);
        DayCell second = hits.get(1);
        if (first.orderId == null || second.orderId == null
                || ("RENT".equals(first.state) && "RENT".equals(second.state))) return null;
        for (EquipmentDirectShipPlan plan : plans) {
            if (plan == null || !EquipmentDirectShipPlanService.PLANNED.equals(plan.getStatus())) continue;
            boolean matches = (Objects.equals(plan.getFromOrderId(), first.orderId)
                    && Objects.equals(plan.getToOrderId(), second.orderId))
                    || (Objects.equals(plan.getFromOrderId(), second.orderId)
                    && Objects.equals(plan.getToOrderId(), first.orderId));
            if (!matches) continue;
            // The schedule query has no endpoint ordering guarantee.  Normalize by the
            // persisted edge before applying the directional handoff policy; otherwise
            // an ID-ordered "to" row followed by a "from" row is rendered as a conflict.
            RentalOrder from = Objects.equals(plan.getFromOrderId(), first.orderId) ? first.order : second.order;
            RentalOrder to = Objects.equals(plan.getToOrderId(), first.orderId) ? first.order : second.order;
            if (!DirectShipHandoffPolicy.isGreenPlannedHandoff(plan, from, to)) continue;
            DayCell chosen = DayCell.copy(preferRent(hits));
            chosen.state = "DIRECT_SHIP_PLANNED";
            chosen.conflict = false;
            return chosen;
        }
        return null;
    }

    private Map<Long, List<EquipmentDirectShipPlan>> loadDirectShipPlans(List<Equipment> equipment) {
        if (directShipPlanRepository == null || equipment == null || equipment.isEmpty()) {
            return Collections.emptyMap();
        }
        List<Long> ids = equipment.stream().map(Equipment::getId).collect(Collectors.toList());
        List<EquipmentDirectShipPlan> plans = directShipPlanRepository.findPlannedByEquipmentIds(ids);
        if (plans == null) return Collections.emptyMap();
        return plans.stream().filter(Objects::nonNull)
                .collect(Collectors.groupingBy(EquipmentDirectShipPlan::getEquipmentId));
    }

    private DayCell preferRent(List<DayCell> hits) {
        return hits.stream()
                .filter(h -> "RENT".equals(h.state))
                .findFirst()
                .orElse(hits.get(0));
    }

    private DayCell executedHandoffCell(List<RentalOrder> orders, LocalDate day) {
        if (orders == null || orders.isEmpty()) return null;
        Map<Long, RentalOrder> byId = orders.stream()
                .filter(order -> order != null && order.getId() != null)
                .collect(Collectors.toMap(RentalOrder::getId, order -> order, (first, ignored) -> first));
        List<DayCell> handoffs = new ArrayList<>();
        Set<Long> endpointIds = new java.util.HashSet<>();
        for (RentalOrder from : orders) {
            if (from == null || from.getDirectShipToOrderId() == null) continue;
            RentalOrder to = byId.get(from.getDirectShipToOrderId());
            if (!DirectShipHandoffPolicy.occupiesExecutedDirectShipGap(from, to, day)) continue;
            LocalDate dispatchDay = from.getDirectShipAt().toLocalDate();
            handoffs.add(DayCell.ofOrder(day.isBefore(dispatchDay) ? "RETURN" : "SEND",
                    day.isBefore(dispatchDay) ? from : to));
            endpointIds.add(from.getId());
            endpointIds.add(to.getId());
        }
        if (handoffs.isEmpty()) return null;
        if (handoffs.size() > 1) return conflictCell(handoffs.get(0).order);
        for (RentalOrder order : orders) {
            if (order == null || endpointIds.contains(order.getId())) continue;
            if (matchOrderDay(order, day) != null) return conflictCell(order);
        }
        return handoffs.get(0);
    }

    private DayCell conflictCell(RentalOrder order) {
        if (order == null) return conflictCell();
        DayCell conflict = DayCell.ofOrder("OVERLAP", order);
        conflict.conflict = true;
        return conflict;
    }

    private DayCell conflictCell() {
        DayCell conflict = DayCell.of("OVERLAP");
        conflict.conflict = true;
        return conflict;
    }

    private DayCell matchOrderDay(RentalOrder order, LocalDate day) {
        if (order == null || order.getStartDate() == null || order.getEndDate() == null
                || OrderStatusRules.PENDING.equals(order.getStatus())
                || OrderStatusRules.CANCELLED.equals(order.getStatus())) return null;
        int sendDays = order.getSendEstimateDays() != null ? order.getSendEstimateDays() : 0;
        int returnDays = order.getReturnEstimateDays() != null ? order.getReturnEstimateDays() : 0;
        String status = order.getStatus();

        if (OrderStatusRules.COMPLETED.equals(status)) {
            if (returnDays <= 0) return null;
            LocalDate retStart = order.getEndDate().plusDays(1);
            LocalDate retEnd = order.getEndDate().plusDays(returnDays);
            if (!day.isBefore(retStart) && !day.isAfter(retEnd)) {
                return DayCell.ofOrder("RETURN", order);
            }
            return null;
        }

        // 租赁期优先
        if (!day.isBefore(order.getStartDate()) && !day.isAfter(order.getEndDate())) {
            return DayCell.ofOrder("RENT", order);
        }
        if (sendDays > 0) {
            LocalDate sendStart = order.getStartDate().minusDays(sendDays);
            LocalDate sendEnd = order.getStartDate().minusDays(1);
            if (!day.isBefore(sendStart) && !day.isAfter(sendEnd)) {
                return DayCell.ofOrder("SEND", order);
            }
        }
        if (returnDays > 0) {
            LocalDate retStart = order.getEndDate().plusDays(1);
            LocalDate retEnd = order.getEndDate().plusDays(returnDays);
            if (!day.isBefore(retStart) && !day.isAfter(retEnd)) {
                return DayCell.ofOrder("RETURN", order);
            }
        }
        return null;
    }

    private StreakInfo calcVacantStreak(List<String> states) {
        StreakInfo info = new StreakInfo();
        int run = 0;
        Integer firstVacantIdx = null;
        int firstVacantLen = 0;
        boolean countingFirst = false;

        for (int i = 0; i < states.size(); i++) {
            String s = states.get(i);
            if ("VACANT".equals(s)) {
                info.vacant++;
                run++;
                info.maxStreak = Math.max(info.maxStreak, run);
                if (firstVacantIdx == null) {
                    firstVacantIdx = i;
                    countingFirst = true;
                    firstVacantLen = 1;
                } else if (countingFirst) {
                    firstVacantLen++;
                }
            } else {
                if (!"MAINTENANCE".equals(s) && !"BROKEN".equals(s)) {
                    info.occupied++;
                }
                run = 0;
                countingFirst = false;
            }
        }
        // 从今天起的连续空置
        info.currentStreak = 0;
        for (String s : states) {
            if ("VACANT".equals(s)) info.currentStreak++;
            else break;
        }
        info.nextVacantStart = firstVacantIdx;
        info.nextVacantLength = firstVacantLen;
        return info;
    }

    /**
     * 排机看板点击色块后展示的订单明细。调用方需先通过 DataScope.canViewOrder 判权，
     * 因此这里不再重复判权；只输出看板需要的只读字段，不含身份证等敏感信息。
     */
    private Map<String, Object> buildOrderDetail(RentalOrder order, Map<Long, String> depositPlatformCodes) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("orderId", order.getId());
        detail.put("orderNo", order.getOrderNo());
        detail.put("status", order.getStatus());
        detail.put("customerName", order.getCustomerName());
        detail.put("customerMobile", order.getCustomerMobile());
        detail.put("customerAddress", order.getCustomerAddress());
        detail.put("startDate", order.getStartDate() == null ? null : order.getStartDate().format(DAY_FMT));
        detail.put("endDate", order.getEndDate() == null ? null : order.getEndDate().format(DAY_FMT));
        detail.put("rentalDays", order.getRentalDays());
        detail.put("totalRentalFee", order.getTotalRentalFee());
        detail.put("orderProfit", order.getOrderProfit());
        detail.put("depositType", order.getDepositType());
        detail.put("depositPlatformName", order.getDepositPlatformName());
        // 复用订单模块的判定，避免前端再照抄一遍「什么算走牛牛免押」的规则
        String activePlatformCode = order.getDepositPlatformId() == null ? null
                : depositPlatformCodes.get(order.getDepositPlatformId());
        detail.put("niuniuRequired", RentalRiskEnrichmentService.isNiuniuRequired(order, activePlatformCode));
        detail.put("depositStatus", order.getDepositStatus());
        detail.put("niuniuDepositNo", order.getNiuniuDepositNo());
        detail.put("logisticsCompanyName", order.getLogisticsCompanyName());
        detail.put("trackingNoSend", order.getTrackingNoSend());
        detail.put("trackingNoReturn", order.getTrackingNoReturn());
        detail.put("sendEstimateDays", order.getSendEstimateDays());
        detail.put("returnEstimateDays", order.getReturnEstimateDays());
        detail.put("platformName", order.getPlatformName());
        detail.put("platformMerchantName", order.getPlatformMerchantName());
        detail.put("depositPlatformName", order.getDepositPlatformName());
        detail.put("depositPlatformMerchantName", order.getDepositPlatformMerchantName());
        detail.put("promoterName", order.getPromoterName());
        detail.put("remark", order.getRemark());
        return detail;
    }

    private Map<Long, String> resolveDepositPlatformCodes(Map<Long, List<RentalOrder>> ordersByEquipment) {
        if (depositPlatformRepository == null || ordersByEquipment == null || ordersByEquipment.isEmpty()) {
            return Collections.emptyMap();
        }
        Set<Long> platformIds = ordersByEquipment.values().stream().filter(Objects::nonNull)
                .flatMap(List::stream).filter(Objects::nonNull).map(RentalOrder::getDepositPlatformId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        if (platformIds.isEmpty()) return Collections.emptyMap();
        return depositPlatformRepository.selectList(new LambdaQueryWrapper<DepositPlatform>()
                        .in(DepositPlatform::getId, platformIds)
                        .eq(DepositPlatform::getDeleteStatus, false))
                .stream().filter(Objects::nonNull).filter(platform -> platform.getId() != null)
                .filter(platform -> org.springframework.util.StringUtils.hasText(platform.getCode()))
                .collect(Collectors.toMap(DepositPlatform::getId, DepositPlatform::getCode, (left, right) -> left));
    }

    private static class DayCell {
        String state;
        Long orderId;
        String orderNo;
        String orderStatus;
        String customerName;
        boolean conflict;
        RentalOrder order;

        static DayCell of(String state) {
            DayCell c = new DayCell();
            c.state = state;
            return c;
        }

        static DayCell ofOrder(String state, RentalOrder order) {
            DayCell c = new DayCell();
            c.state = state;
            c.order = order;
            c.orderId = order.getId();
            c.orderNo = order.getOrderNo();
            c.orderStatus = order.getStatus();
            c.customerName = order.getCustomerName();
            return c;
        }

        static DayCell copy(DayCell src) {
            DayCell c = new DayCell();
            c.state = src.state;
            c.orderId = src.orderId;
            c.orderNo = src.orderNo;
            c.orderStatus = src.orderStatus;
            c.customerName = src.customerName;
            c.conflict = src.conflict;
            c.order = src.order;
            return c;
        }
    }

    private static class StreakInfo {
        int vacant;
        int occupied;
        int maxStreak;
        int currentStreak;
        Integer nextVacantStart;
        int nextVacantLength;
    }

    private static class CategoryAgg {
        Long categoryId;
        String categoryName;
        int equipmentCount;
        /** 可租台数（排除维修），用于临期/周末比例分母 */
        int rentableCount;
        int vacantDays;
        int occupiedDays;
        int maxVacantStreak;
        int maxCurrentStreak;
        int lastMinuteFreeCount;
        Integer lastMinuteStartIdx;
        int lastMinuteGapDays;
        BigDecimal purchaseSum = BigDecimal.ZERO;
        int purchaseCount;
    }

    private static class CostFloor {
        boolean hasAssetCost;
        String assetLabel;
        BigDecimal assetCost;
        BigDecimal recoveryPerDay = BigDecimal.ZERO;
        BigDecimal sendPerDay = BigDecimal.ZERO;
        BigDecimal feeRateSum = BigDecimal.ZERO;
        BigDecimal variableDaily = BigDecimal.ZERO;
        BigDecimal dailyCost = BigDecimal.ZERO;
        BigDecimal minAcceptable = BigDecimal.ZERO;
    }
}
