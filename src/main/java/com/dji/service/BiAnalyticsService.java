package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.common.OrderStatusRules;
import com.dji.common.EquipmentCostAmounts;
import com.dji.common.EquipmentStatusRules;
import com.dji.entity.EquipmentSale;
import com.dji.repository.EquipmentSaleRepository;
import com.dji.security.SecurityUtils;
import com.dji.entity.Category;
import com.dji.entity.Equipment;
import com.dji.common.OrderAmounts;
import com.dji.entity.RentalOrder;
import com.dji.repository.CategoryRepository;
import com.dji.repository.EquipmentRepository;
import com.dji.repository.RentalOrderRepository;
import com.dji.security.DataScope;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * BI 分析。
 *
 * <p><b>统一口径（改动前务必先看这里）：</b></p>
 * <ul>
 *   <li>时间归属，两种口径可选：<br>
 *       {@code start}（默认）整笔算在<b>租期开始日</b>那个桶，即「这个月做了多少生意」，
 *       与排机看板同源，日常对账直观；<br>
 *       {@code accrual} 把金额<b>按天摊到整条租期</b>，跨月长租各月分摊，
 *       月度趋势不会被个别长单拉得忽高忽低，更接近权责发生制。<br>
 *       两种口径都不是下单时间，也不是完成时间。</li>
 *   <li>订单范围：待确认仅计意向数量；正式订单分为已完成与进行中预计两条线返回，前端实线/虚线区分，
 *       这样当月进行中的单不会凭空消失，也不会和已落袋的钱混在一起。</li>
 *   <li>金额：GMV 取 {@code total_rental_fee + accessory_fee}（见 {@link com.dji.common.OrderAmounts}）；
 *       利润统一走 {@link OrderProfitCalculator}，
 *       与订单列表、工作台的口径保持一致，避免两个页面对不上账。</li>
 *   <li>数据范围：全部查询都套 {@link DataScope}，非全量权限的用户只看得到自己的单。</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class BiAnalyticsService {
    @org.springframework.beans.factory.annotation.Autowired
    private PayrollAccountingService payrollAccounting;

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy-MM");
    private static final DateTimeFormatter YEAR = DateTimeFormatter.ofPattern("yyyy");
    private static final int SCALE = 2;
    private static final int ALLOCATION_SCALE = 16;
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    /** 维度排行最多返回多少条，避免设备多了把响应撑爆 */
    private static final int TOP_LIMIT = 50;

    private final RentalOrderRepository rentalOrderRepository;
    private final EquipmentRepository equipmentRepository;
    private final CategoryRepository categoryRepository;
    private final OrderProfitCalculator profitCalculator;
    private final EquipmentSaleRepository equipmentSaleRepository;
    private final DashboardService dashboardService;

    /** Cumulative, unfiltered values share the workbench calculation, including personal scope. */
    public Map<String, Object> overview() {
        if (!SecurityUtils.hasPermission("bi:view") || !SecurityUtils.hasPermission("dashboard:list")) {
            throw new SecurityException("无权限访问");
        }
        Map<String, Object> stats = dashboardService.getStats();
        boolean all = "all".equals(stats.get("dataScope"));
        boolean amountsVisible = SecurityUtils.hasPermission("equipment:sell");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("dataScope", stats.get("dataScope"));
        result.put("operatingProfit", stats.get("totalProfit"));
        result.put("completedRentalProfit", stats.get("totalRentalProfit"));
        for(String key:Arrays.asList("totalBenefitIncome","totalBenefitPlatformFee","inflightBenefitIncome","benefitPendingCount","benefitPendingAmount")) result.put(key,stats.get(key));
        result.put("cashFlowNet", stats.get("cfNetAll"));
        for (String key : Arrays.asList("totalSalaryCost","salaryPaidAmount","salaryUnpaidAmount","lastSalaryMonth")) result.put(key, stats.get(key));
        result.put("machineNetCost", all && amountsVisible ? stats.get("totalEquipmentCost") : null);
        // The difference between operating and net profits reveals sale-derived costs too.
        result.put("netTotalProfit", !all || amountsVisible ? stats.get("netTotalProfit") : null);
        result.put("machineCostVisible", all && amountsVisible);
        result.put("asOf", LocalDateTime.now(BUSINESS_ZONE));
        return result;
    }

    // ══════════════════════════════════════════════════════════
    //  趋势
    // ══════════════════════════════════════════════════════════

    /**
     * 时间趋势：GMV、利润、订单数、客单价。
     *
     * @param granularity day / month / year
     */
    public Map<String, Object> trend(LocalDate start, LocalDate end, String granularity,
                                     String attribution, BiFilter filter) {
        LocalDate[] range = normalizeRange(start, end);
        List<RentalOrder> orders = loadOrders(range[0], range[1], filter, attribution);

        List<String> buckets = buildBuckets(range[0], range[1], granularity);
        Map<String, Agg> done = emptyAgg(buckets);
        Map<String, Agg> flying = emptyAgg(buckets);

        for (RentalOrder order : orders) {
            if (!isOfficial(order)) continue;
            BigDecimal orderProfit = profitCalculator.calcOrderProfit(order);
            Map<String, Agg> target = OrderStatusRules.COMPLETED.equals(order.getStatus()) ? done : flying;
            allocate(order, range[0], range[1], granularity, attribution).forEach((key, weight) -> {
                Agg agg = target.get(key);
                if (agg != null) agg.add(order, orderProfit, weight);
            });
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("attribution", normalizeAttribution(attribution));
        result.put("buckets", buckets);
        Map<String, Object> summary = summaryOf(orders, range[0], range[1], attribution);
        result.put("completed", seriesOf(buckets, done, castMap(summary.get("completed"))));
        result.put("inflight", seriesOf(buckets, flying, castMap(summary.get("inflight"))));
        result.put("pendingCount", summary.get("pendingCount"));
        boolean salaryVisible = DataScope.canViewAllOrders() && (filter == null || (!StringUtils.hasText(filter.platformName) && !StringUtils.hasText(filter.promoterName)));
        result.put("periodSalaryCost", salaryVisible && payrollAccounting != null ? payrollAccounting.periodCost(range[0], range[1], filter == null ? null : filter.categoryId) : null);
        result.put("salaryCostVisible", salaryVisible);
        result.put("summary", summary);
        return result;
    }

    // ══════════════════════════════════════════════════════════
    //  维度下钻
    // ══════════════════════════════════════════════════════════

    /**
     * 按维度聚合排行。
     *
     * @param dimension category（机型）/ equipment（单台 SN）/ platform（接单平台）/ promoter（推广员）
     */
    public List<Map<String, Object>> breakdown(LocalDate start, LocalDate end, String dimension,
                                               String attribution, BiFilter filter) {
        LocalDate[] range = normalizeRange(start, end);
        List<RentalOrder> orders = loadOrders(range[0], range[1], filter, attribution);
        Function<RentalOrder, String> keyOf = dimensionKey(dimension, orders);

        Map<String, List<RentalOrder>> grouped = orders.stream()
                .collect(Collectors.groupingBy(keyOf, LinkedHashMap::new, Collectors.toList()));
        BigDecimal totalGmv = orders.stream().filter(BiAnalyticsService::isOfficial)
                .map(o -> OrderAmounts.revenue(o).multiply(inRangeWeight(o, range[0], range[1], attribution)))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        List<Map<String, Object>> rows = new ArrayList<>();
        grouped.forEach((name, list) -> {
            Map<String, Object> summary = summaryOf(list, range[0], range[1], attribution);
            Map<String, Object> row = new LinkedHashMap<>(castMap(summary.get("total")));
            if (((Number) row.get("orderCount")).intValue() == 0) return;
            row.put("name", name);
            row.put("gmvShare", ratio((BigDecimal) row.get("gmv"), totalGmv));
            row.put("completed", summary.get("completed"));
            row.put("inflight", summary.get("inflight"));
            row.put("pendingCount", summary.get("pendingCount"));
            rows.add(row);
        });
        rows.sort((l, r) -> ((BigDecimal) r.get("gmv")).compareTo((BigDecimal) l.get("gmv")));
        return rows.size() > TOP_LIMIT ? rows.subList(0, TOP_LIMIT) : rows;
    }

    // ══════════════════════════════════════════════════════════
    //  设备回本
    // ══════════════════════════════════════════════════════════

    /**
     * 单台设备的出租天数、利用率与回本进度。
     *
     * <p>利用率分母用「设备可服役天数」：激活日（没有就用购买日/创建日）到今天，
     * 与区间取交集，避免刚买两天的新机因为分母太小显示成 100%。</p>
     */
    public List<Map<String, Object>> equipmentRoi(LocalDate start, LocalDate end, BiFilter filter) {
        return equipmentRoi(start, end, filter, "ALL");
    }

    public List<Map<String, Object>> equipmentRoi(LocalDate start, LocalDate end, BiFilter filter, String assetStatus) {
        LocalDate[] range = normalizeRange(start, end);
        String selection = StringUtils.hasText(assetStatus) ? assetStatus.toUpperCase(java.util.Locale.ROOT) : "ALL";
        if (!java.util.Arrays.asList("ALL", "UNSOLD", "SOLD").contains(selection)) {
            throw new IllegalArgumentException("设备范围无效");
        }
        List<RentalOrder> period = loadOrders(range[0], range[1], filter, ATTR_ACCRUAL).stream()
                .filter(BiAnalyticsService::isOfficial).collect(Collectors.toList());
        // Full visible history, deliberately without period, category, platform or promoter filters.
        List<RentalOrder> history = loadVisibleOfficialHistory();
        Map<Long, List<RentalOrder>> lifetimeByDevice = ordersByDevice(history);
        Map<Long, List<RentalOrder>> periodByDevice = ordersByDevice(period);
        LambdaQueryWrapper<Equipment> query = new LambdaQueryWrapper<Equipment>().eq(Equipment::getDeleteStatus, false);
        if (filter != null && filter.categoryId != null) query.eq(Equipment::getCategoryId, filter.categoryId);
        if ("SOLD".equals(selection)) query.eq(Equipment::getStatus, EquipmentStatusRules.SOLD);
        if ("UNSOLD".equals(selection)) query.ne(Equipment::getStatus, EquipmentStatusRules.SOLD);
        boolean channelFilter = filter != null && (StringUtils.hasText(filter.platformName) || StringUtils.hasText(filter.promoterName));
        Set<Long> allowed = null;
        if (!DataScope.canViewAllOrders()) allowed = new LinkedHashSet<>(lifetimeByDevice.keySet());
        if (channelFilter) {
            if (allowed == null) allowed = new LinkedHashSet<>(periodByDevice.keySet());
            else allowed.retainAll(periodByDevice.keySet());
        }
        if (allowed != null) {
            if (allowed.isEmpty()) return Collections.emptyList();
            query.in(Equipment::getId, allowed);
        }
        List<Equipment> devices = equipmentRepository.selectList(query);
        Set<Long> soldIds = devices.stream().filter(e -> EquipmentStatusRules.isSold(e.getStatus()))
                .map(Equipment::getId).collect(Collectors.toSet());
        Map<Long, EquipmentSale> sales = soldIds.isEmpty() ? Collections.emptyMap()
                : equipmentSaleRepository.selectList(new LambdaQueryWrapper<EquipmentSale>()
                        .eq(EquipmentSale::getDeleteStatus, false).in(EquipmentSale::getEquipmentId, soldIds)).stream()
                        .collect(Collectors.toMap(EquipmentSale::getEquipmentId, Function.identity(), (l,r) -> l));
        Map<Long, String> categoryNames = categoryNameMap();
        boolean saleVisible = SecurityUtils.hasPermission("equipment:sell");
        boolean settlementVisible = SecurityUtils.hasPermission("equipment:settle");
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Equipment device : devices) {
            Long id = device.getId();
            List<RentalOrder> list = periodByDevice.getOrDefault(id, Collections.emptyList());
            List<RentalOrder> lifetime = lifetimeByDevice.getOrDefault(id, Collections.emptyList());
            EquipmentSale sale = sales.get(id);
            boolean sold = EquipmentStatusRules.isSold(device.getStatus());
            BigDecimal purchase = sold ? (sale == null ? null : sale.getPurchasePriceSnapshot()) : device.getPrice();
            BigDecimal recovered = sold ? (sale == null ? null : sale.getSalePrice()) : BigDecimal.ZERO;
            BigDecimal cost = EquipmentCostAmounts.netCost(purchase, recovered);
            BigDecimal completed = sumProfit(lifetime, true);
            BigDecimal forecast = sumProfit(lifetime, false);
            boolean payrollVisible = DataScope.canViewAllOrders();
            BigDecimal salary = payrollVisible && payrollAccounting != null ? payrollAccounting.deviceCost(id) : BigDecimal.ZERO;
            LocalDate[] service = serviceRange(device, sale, lifetime, range[0], range[1]);
            long serviceDays = service[1].isBefore(service[0]) ? 0 : service[1].toEpochDay() - service[0].toEpochDay() + 1;
            long rentedDays = uniqueRentalDays(list, service[0], service[1]);
            Map<String, Object> periodSummary = summaryOf(list, range[0], range[1], ATTR_ACCRUAL);
            Map<String, Object> amounts = castMap(periodSummary.get("total"));
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("equipmentId", id); row.put("sn", device.getSn()); row.put("name", device.getName());
            row.put("categoryName", categoryNames.get(device.getCategoryId())); row.put("status", device.getStatus());
            row.put("orderCount", list.size()); row.put("rentedDays", rentedDays); row.put("serviceDays", serviceDays);
            row.put("utilization", serviceDays == 0 ? BigDecimal.ZERO : ratio(BigDecimal.valueOf(rentedDays), BigDecimal.valueOf(serviceDays)));
            row.put("gmv", amounts.get("gmv")); row.put("profit", amounts.get("profit"));
            row.put("completed", periodSummary.get("completed")); row.put("inflight", periodSummary.get("inflight"));
            row.put("purchasePrice", saleVisible || !sold ? purchase : null);
            row.put("salePrice", saleVisible ? recovered : null);
            row.put("machineNetCost", saleVisible && cost != null ? scale(cost) : null);
            row.put("lifetimeProfit", scale(completed)); // Compatible alias; only completed rental profit is realized.
            row.put("lifetimeCompletedProfit", scale(completed)); row.put("lifetimeInflightProfit", scale(forecast));
            row.put("salaryAllocatedCost", payrollVisible ? scale(salary) : null);
            row.put("periodSalaryCost", payrollVisible && payrollAccounting != null ? payrollAccounting.devicePeriodCost(id, range[0], range[1]) : null);
            row.put("lifetimeNetReturn", saleVisible && cost != null ? scale(completed.subtract(salary).subtract(cost)) : null);
            row.put("paybackRate", saleVisible && purchase != null && purchase.signum() > 0 && recovered != null
                    ? ratio(completed.subtract(salary).add(recovered), purchase) : null);
            row.put("lifetimeProjectedNetReturn", saleVisible && cost != null
                    ? scale(completed.add(forecast).subtract(salary).subtract(cost)) : null);
            // Keep display rounding separate from money rounding (13.6474... must display as 13.6%, not 13.7%).
            row.put("projectedPaybackRate", saleVisible && purchase != null && purchase.signum() > 0 && recovered != null
                    ? completed.add(forecast).subtract(salary).add(recovered).multiply(BigDecimal.valueOf(100))
                        .divide(purchase, ALLOCATION_SCALE, RoundingMode.HALF_UP) : null);
            row.put("purchasePriceMissing", saleVisible ? purchase == null || purchase.signum() <= 0 : null);
            row.put("saleAmountsVisible", saleVisible); row.put("settlementVisible", settlementVisible);
            row.put("soldAt", sale == null ? null : sale.getSoldAt());
            row.put("settlementStatus", settlementVisible && sale != null ? sale.getSettlementStatus() : null);
            row.put("settlementDate", settlementVisible && sale != null ? sale.getSettlementDate() : null);
            row.put("settlementNote", settlementVisible && sale != null ? sale.getSettlementNote() : null);
            rows.add(row);
        }
        rows.sort((l,r) -> {
            int amount = ((BigDecimal)r.get("gmv")).compareTo((BigDecimal)l.get("gmv"));
            return amount != 0 ? amount : ((Long)l.get("equipmentId")).compareTo((Long)r.get("equipmentId"));
        });
        return rows;
    }

    // ══════════════════════════════════════════════════════════
    //  租期分布与客户画像
    // ══════════════════════════════════════════════════════════

    /** 租期天数分布（对齐 1/3/7/14/30 天套餐档）+ 客单价 */
    public Map<String, Object> rentalProfile(LocalDate start, LocalDate end, BiFilter filter) {
        return rentalProfile(start, end, filter, "start");
    }

    public Map<String, Object> rentalProfile(LocalDate start, LocalDate end, BiFilter filter, String attribution) {
        LocalDate[] range = normalizeRange(start, end);
        List<RentalOrder> orders = loadOrders(range[0], range[1], filter, attribution);

        String[] labels = {"1天", "2-3天", "4-7天", "8-14天", "15-30天", "30天以上"};
        int[] counts = new int[labels.length];
        BigDecimal[] gmvs = new BigDecimal[labels.length];
        java.util.Arrays.fill(gmvs, BigDecimal.ZERO);

        for (RentalOrder order : orders) {
            if (!isOfficial(order)) continue;
            int idx = bucketOfDays(order.getRentalDays());
            counts[idx]++;
            gmvs[idx] = gmvs[idx].add(OrderAmounts.revenue(order).multiply(inRangeWeight(order, range[0], range[1], attribution)));
        }

        List<Map<String, Object>> buckets = new ArrayList<>();
        for (int i = 0; i < labels.length; i++) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("label", labels[i]);
            item.put("orderCount", counts[i]);
            item.put("gmv", scale(gmvs[i]));
            buckets.add(item);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("buckets", buckets);
        result.put("summary", summaryOf(orders, range[0], range[1], attribution));
        return result;
    }

    /**
     * 客户来源与复购。
     * <p>客户身份用手机号识别（同一手机号视为同一人）；没留手机号的单不参与复购统计。</p>
     */
    public Map<String, Object> customerInsight(LocalDate start, LocalDate end, BiFilter filter) {
        return customerInsight(start, end, filter, "start");
    }

    public Map<String, Object> customerInsight(LocalDate start, LocalDate end, BiFilter filter, String attribution) {
        LocalDate[] range = normalizeRange(start, end);
        List<RentalOrder> orders = loadOrders(range[0], range[1], filter, attribution);
        int pendingCount = (int) orders.stream().filter(o -> OrderStatusRules.PENDING.equals(o.getStatus())).count();
        orders = orders.stream().filter(BiAnalyticsService::isOfficial).collect(Collectors.toList());

        Map<String, Integer> byCustomer = new HashMap<>();
        for (RentalOrder order : orders) {
            if (!StringUtils.hasText(order.getCustomerMobile())) continue;
            byCustomer.merge(order.getCustomerMobile().trim(), 1, Integer::sum);
        }
        long repeatCustomers = byCustomer.values().stream().filter(c -> c > 1).count();
        int totalCustomers = byCustomer.size();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("pendingCount", pendingCount);
        result.put("customerCount", totalCustomers);
        result.put("repeatCustomerCount", repeatCustomers);
        result.put("repeatRate", ratio(BigDecimal.valueOf(repeatCustomers),
                BigDecimal.valueOf(totalCustomers)));
        result.put("byPlatform", breakdown(range[0], range[1], "platform", attribution, filter));
        result.put("byPromoter", breakdown(range[0], range[1], "promoter", attribution, filter));
        return result;
    }

    /** 筛选器可选项，供前端下拉使用 */
    public Map<String, Object> filterOptions() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("categories", categoryRepository.selectList(
                        new LambdaQueryWrapper<Category>().eq(Category::getDeleteStatus, false))
                .stream().map(c -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", c.getId());
                    item.put("name", c.getName());
                    return item;
                }).collect(Collectors.toList()));

        LambdaQueryWrapper<RentalOrder> wrapper = ReportingLedgerScope.orders();
        List<RentalOrder> orders = rentalOrderRepository.selectList(wrapper);
        result.put("platforms", distinct(orders, RentalOrder::getPlatformName));
        result.put("promoters", distinct(orders, RentalOrder::getPromoterName));
        return result;
    }

    // ══════════════════════════════════════════════════════════
    //  内部实现
    // ══════════════════════════════════════════════════════════

    /** 查询条件容器，避免每个方法都拖一串参数 */
    public static final class BiFilter {
        private final Long categoryId;
        private final String platformName;
        private final String promoterName;

        public BiFilter(Long categoryId, String platformName, String promoterName) {
            this.categoryId = categoryId;
            this.platformName = platformName;
            this.promoterName = promoterName;
        }
    }

    /** 摊分口径：按天把金额摊到租期里 */
    public static final String ATTR_ACCRUAL = "accrual";

    private static String normalizeAttribution(String attribution) {
        return ATTR_ACCRUAL.equals(attribution) ? ATTR_ACCRUAL : "start";
    }

    private List<RentalOrder> loadOrders(LocalDate start, LocalDate end, BiFilter filter,
                                          String attribution) {
        LambdaQueryWrapper<RentalOrder> wrapper = ReportingLedgerScope.orders()
                .in(RentalOrder::getStatus, java.util.Arrays.asList("COMPLETED", "CONFIRMED", "SHIPPED", "DELIVERED", "RETURNING", "SENT", "PENDING"))
                .isNotNull(RentalOrder::getStartDate);
        if (ATTR_ACCRUAL.equals(normalizeAttribution(attribution))) {
            // 摊分口径下，区间之前开始、区间之内仍在租的单也要算进来，
            // 否则跨月长租在后半段月份会完全消失
            wrapper.le(RentalOrder::getStartDate, end)
                    .ge(RentalOrder::getEndDate, start);
        } else {
            wrapper.ge(RentalOrder::getStartDate, start)
                    .le(RentalOrder::getStartDate, end);
        }
        if (filter != null) {
            if (StringUtils.hasText(filter.platformName)) {
                wrapper.eq(RentalOrder::getPlatformName, filter.platformName);
            }
            if (StringUtils.hasText(filter.promoterName)) {
                wrapper.eq(RentalOrder::getPromoterName, filter.promoterName);
            }
        }
        List<RentalOrder> orders = rentalOrderRepository.selectList(wrapper);

        // 分类不在订单表上，要经设备表反查，所以放到内存里过滤
        if (filter != null && filter.categoryId != null) {
            Set<Long> equipmentIds = equipmentIdsOfCategory(filter.categoryId);
            orders = orders.stream()
                    .filter(o -> o.getEquipmentId() != null && equipmentIds.contains(o.getEquipmentId()))
                    .collect(Collectors.toList());
        }
        return orders;
    }

    private Set<Long> equipmentIdsOfCategory(Long categoryId) {
        return new LinkedHashSet<>(equipmentRepository.findHistoricalIdsByCategory(categoryId));
    }

    private Function<RentalOrder, String> dimensionKey(String dimension, List<RentalOrder> orders) {
        if ("platform".equals(dimension)) {
            return o -> blankAs(o.getPlatformName(), "未标记平台");
        }
        if ("promoter".equals(dimension)) {
            return o -> blankAs(o.getPromoterName(), "无推广员");
        }
        if ("equipment".equals(dimension)) {
            return o -> blankAs(o.getEquipmentName(), "未绑定设备")
                    + (StringUtils.hasText(o.getEquipmentSn()) ? " / " + o.getEquipmentSn() : "");
        }
        // 默认按机型：订单上没有分类字段，先把涉及的设备一次性查出来做映射
        Map<Long, String> equipmentToCategory = equipmentCategoryMap(orders);
        return o -> {
            String name = o.getEquipmentId() == null ? null : equipmentToCategory.get(o.getEquipmentId());
            return blankAs(name, "未知机型");
        };
    }

    private Map<Long, String> equipmentCategoryMap(List<RentalOrder> orders) {
        Set<Long> ids = orders.stream().map(RentalOrder::getEquipmentId)
                .filter(java.util.Objects::nonNull).collect(Collectors.toSet());
        if (ids.isEmpty()) return Collections.emptyMap();
        Map<Long, String> categoryNames = categoryNameMap();
        return equipmentRepository.findHistoricalByIds(ids).stream()
                .filter(e -> e.getCategoryId() != null)
                .collect(Collectors.toMap(Equipment::getId,
                        e -> blankAs(categoryNames.get(e.getCategoryId()), "未知机型"), (l, r) -> l));
    }

    private Map<Long, String> categoryNameMap() {
        return categoryRepository.selectList(
                        new LambdaQueryWrapper<Category>().eq(Category::getDeleteStatus, false))
                .stream().collect(Collectors.toMap(Category::getId, Category::getName, (l, r) -> l));
    }

    /**
     * 把一张订单的金额分配到各时间桶上。
     *
     * <p>start 口径：整笔算在租期开始那个桶，权重 1。<br>
     * accrual 口径：按<b>整条租期</b>的天数均摊到每一天，再按桶汇总；
     * 分母用订单完整租期而不是区间内天数，这样跨月长租各月加起来正好等于一整单，不会重复计算。</p>
     *
     * @return 桶 → 权重（0~1）
     */
    private Map<String, BigDecimal> allocate(RentalOrder order, LocalDate start, LocalDate end,
                                              String granularity, String attribution) {
        DateTimeFormatter fmt = formatterOf(granularity);
        if (!ATTR_ACCRUAL.equals(normalizeAttribution(attribution))) {
            LocalDate day = order.getStartDate();
            return day == null ? Collections.emptyMap()
                    : Collections.singletonMap(day.format(fmt), BigDecimal.ONE);
        }
        if (order.getStartDate() == null || order.getEndDate() == null) {
            return Collections.emptyMap();
        }
        long totalDays = order.getEndDate().toEpochDay() - order.getStartDate().toEpochDay() + 1;
        if (totalDays <= 0) return Collections.emptyMap();

        LocalDate from = order.getStartDate().isBefore(start) ? start : order.getStartDate();
        LocalDate to = order.getEndDate().isAfter(end) ? end : order.getEndDate();
        if (to.isBefore(from)) return Collections.emptyMap();

        // 先按桶数天，最后统一除以整条租期天数，避免逐日做除法带来的累积误差
        Map<String, Long> daysPerBucket = new LinkedHashMap<>();
        for (LocalDate cursor = from; !cursor.isAfter(to); cursor = cursor.plusDays(1)) {
            daysPerBucket.merge(cursor.format(fmt), 1L, Long::sum);
        }
        BigDecimal denominator = BigDecimal.valueOf(totalDays);
        Map<String, BigDecimal> weights = new LinkedHashMap<>();
        daysPerBucket.forEach((bucket, days) ->
                weights.put(bucket, BigDecimal.valueOf(days).divide(denominator, ALLOCATION_SCALE, RoundingMode.HALF_UP)));
        return weights;
    }

    /** 整个查询区间内该订单应计入的比例，用于维度聚合与汇总 */
    private BigDecimal inRangeWeight(RentalOrder order, LocalDate start, LocalDate end,
                                      String attribution) {
        if (!ATTR_ACCRUAL.equals(normalizeAttribution(attribution))) {
            return BigDecimal.ONE;
        }
        if (order.getStartDate() == null || order.getEndDate() == null) return BigDecimal.ZERO;
        long totalDays = order.getEndDate().toEpochDay() - order.getStartDate().toEpochDay() + 1;
        if (totalDays <= 0) return BigDecimal.ZERO;
        long inRange = overlapDays(order, start, end);
        return BigDecimal.valueOf(inRange).divide(BigDecimal.valueOf(totalDays), ALLOCATION_SCALE, RoundingMode.HALF_UP);
    }

    private static boolean isOfficial(RentalOrder order) {
        return OrderStatusRules.COMPLETED.equals(order.getStatus()) || OrderStatusRules.isInflight(order.getStatus());
    }

    private List<RentalOrder> loadVisibleOfficialHistory() {
        LambdaQueryWrapper<RentalOrder> query = ReportingLedgerScope.orders()
                .in(RentalOrder::getStatus, java.util.Arrays.asList("COMPLETED", "CONFIRMED", "SHIPPED", "DELIVERED", "RETURNING", "SENT"));
        return rentalOrderRepository.selectList(query);
    }

    private Map<Long,List<RentalOrder>> ordersByDevice(List<RentalOrder> orders) {
        return orders.stream().filter(o -> o.getEquipmentId() != null)
                .collect(Collectors.groupingBy(RentalOrder::getEquipmentId));
    }

    private BigDecimal sumProfit(List<RentalOrder> orders, boolean completed) {
        return orders.stream().filter(o -> completed == OrderStatusRules.COMPLETED.equals(o.getStatus()))
                .map(profitCalculator::calcOrderProfit).map(BiAnalyticsService::nz).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private long uniqueRentalDays(List<RentalOrder> orders, LocalDate from, LocalDate to) {
        if (to.isBefore(from)) return 0;
        Set<LocalDate> rented = new java.util.HashSet<>();
        for (RentalOrder order : orders) {
            if (order.getStartDate() == null || order.getEndDate() == null) continue;
            LocalDate s = order.getStartDate().isBefore(from) ? from : order.getStartDate();
            LocalDate e = order.getEndDate().isAfter(to) ? to : order.getEndDate();
            for (LocalDate date = s; !date.isAfter(e); date = date.plusDays(1)) rented.add(date);
        }
        return rented.size();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object value) { return (Map<String,Object>) value; }

    /** 订单租期与统计区间的交集天数，跨区间的长租只计入落在区间内的部分 */
    private long overlapDays(RentalOrder order, LocalDate start, LocalDate end) {
        if (order.getStartDate() == null || order.getEndDate() == null) return 0;
        LocalDate from = order.getStartDate().isBefore(start) ? start : order.getStartDate();
        LocalDate to = order.getEndDate().isAfter(end) ? end : order.getEndDate();
        return to.isBefore(from) ? 0 : to.toEpochDay() - from.toEpochDay() + 1;
    }

    /** Service intersection in Shanghai; sold assets retain their original fulfillment horizon. */
    private LocalDate[] serviceRange(Equipment equipment, EquipmentSale sale, List<RentalOrder> history,
                                    LocalDate start, LocalDate end) {
        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        LocalDate from = equipment.getActivateDate() != null ? equipment.getActivateDate()
                : equipment.getPurchaseDate() != null ? equipment.getPurchaseDate()
                : equipment.getCreateTime() != null ? equipment.getCreateTime().toLocalDate() : start;
        if (from.isBefore(start)) from = start;
        LocalDate to = end.isAfter(today) ? today : end;
        if (EquipmentStatusRules.isSold(equipment.getStatus()) && sale != null && sale.getSoldAt() != null) {
            LocalDate lastService = sale.getSoldAt().toLocalDate();
            for (RentalOrder order : history) {
                if (order.getEndDate() != null && order.getEndDate().isAfter(lastService)) lastService = order.getEndDate();
            }
            if (lastService.isBefore(to)) to = lastService;
        }
        return new LocalDate[]{from, to};
    }

    private static int bucketOfDays(Integer days) {
        int d = days == null ? 0 : days;
        if (d <= 1) return 0;
        if (d <= 3) return 1;
        if (d <= 7) return 2;
        if (d <= 14) return 3;
        if (d <= 30) return 4;
        return 5;
    }

    private LocalDate[] normalizeRange(LocalDate start, LocalDate end) {
        LocalDate e = end == null ? LocalDate.now(BUSINESS_ZONE) : end;
        LocalDate s = start == null ? e.minusDays(29) : start;
        if (s.isAfter(e)) throw new IllegalArgumentException("开始日期不能晚于结束日期");
        // 上限两年，防止一次拉太多数据把接口拖垮
        if (s.isBefore(e.minusYears(2))) {
            throw new IllegalArgumentException("查询跨度不能超过 2 年");
        }
        return new LocalDate[]{s, e};
    }

    private DateTimeFormatter formatterOf(String granularity) {
        if ("year".equals(granularity)) return YEAR;
        if ("month".equals(granularity)) return MONTH;
        return DAY;
    }

    private List<String> buildBuckets(LocalDate start, LocalDate end, String granularity) {
        DateTimeFormatter fmt = formatterOf(granularity);
        Set<String> keys = new LinkedHashSet<>();
        if ("year".equals(granularity)) {
            for (int y = start.getYear(); y <= end.getYear(); y++) {
                keys.add(String.valueOf(y));
            }
        } else if ("month".equals(granularity)) {
            LocalDate cursor = start.withDayOfMonth(1);
            while (!cursor.isAfter(end)) {
                keys.add(cursor.format(fmt));
                cursor = cursor.plusMonths(1);
            }
        } else {
            LocalDate cursor = start;
            while (!cursor.isAfter(end)) {
                keys.add(cursor.format(fmt));
                cursor = cursor.plusDays(1);
            }
        }
        return new ArrayList<>(keys);
    }

    private Map<String, Agg> emptyAgg(List<String> buckets) {
        Map<String, Agg> map = new LinkedHashMap<>();
        buckets.forEach(b -> map.put(b, new Agg()));
        return map;
    }

    private Map<String, Object> seriesOf(List<String> buckets, Map<String, Agg> data, Map<String, Object> summary) {
        List<BigDecimal> gmv = new ArrayList<>();
        List<BigDecimal> profit = new ArrayList<>();
        List<BigDecimal> rawGmv = new ArrayList<>();
        List<BigDecimal> rawProfit = new ArrayList<>();
        List<Integer> count = new ArrayList<>();
        List<BigDecimal> avgOrderValue = new ArrayList<>();
        for (String bucket : buckets) {
            Agg agg = data.get(bucket);
            rawGmv.add(agg.gmv);
            rawProfit.add(agg.profit);
            gmv.add(scale(agg.gmv));
            profit.add(scale(agg.profit));
            count.add(agg.count);
            avgOrderValue.add(agg.count == 0 ? BigDecimal.ZERO
                    : agg.gmv.divide(BigDecimal.valueOf(agg.count), SCALE, RoundingMode.HALF_UP));
        }
        reconcileRoundedBuckets(gmv, rawGmv, count, (BigDecimal) summary.get("gmv"));
        reconcileRoundedBuckets(profit, rawProfit, count, (BigDecimal) summary.get("profit"));
        for (int i = 0; i < count.size(); i++) {
            avgOrderValue.set(i, count.get(i) == 0 ? BigDecimal.ZERO
                    : gmv.get(i).divide(BigDecimal.valueOf(count.get(i)), SCALE, RoundingMode.HALF_UP));
        }
        Map<String, Object> series = new LinkedHashMap<>();
        series.put("gmv", gmv);
        series.put("profit", profit);
        series.put("orderCount", count);
        series.put("avgOrderValue", avgOrderValue);
        for(String field:Arrays.asList("benefitIncome","benefitPlatformFee","totalRevenue")) {
            List<BigDecimal> raw=new ArrayList<>(), rounded=new ArrayList<>();
            for(String b:buckets){Agg a=data.get(b);BigDecimal value="benefitIncome".equals(field)?a.benefitIncome:"benefitPlatformFee".equals(field)?a.benefitPlatformFee:a.gmv.add(a.benefitIncome);raw.add(value);rounded.add(scale(value));}
            reconcileRoundedBuckets(rounded,raw,count,(BigDecimal)summary.get(field));series.put(field,rounded);
        }
        return series;
    }

    private void reconcileRoundedBuckets(List<BigDecimal> amounts, List<BigDecimal> rawAmounts,
                                          List<Integer> count, BigDecimal total) {
        BigDecimal sum = amounts.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal remainder = total.subtract(sum);
        if (remainder.signum() == 0 || amounts.isEmpty()) return;
        List<Integer> active = new ArrayList<>();
        for (int i = 0; i < count.size(); i++) {
            if (count.get(i) > 0 && rawAmounts.get(i).signum() != 0) active.add(i);
        }
        if (active.isEmpty()) return;
        final int direction = remainder.signum();
        BigDecimal cent = BigDecimal.valueOf(direction, SCALE);
        // Allocate individual cents to the buckets with the largest raw rounding errors.
        // Dumping the whole residual on one date can turn a small positive rental negative.
        while (remainder.signum() != 0) {
            active.removeIf(index -> {
                int rawSign = rawAmounts.get(index).signum();
                int adjustedSign = amounts.get(index).add(cent).signum();
                return rawSign > 0 && adjustedSign < 0 || rawSign < 0 && adjustedSign > 0;
            });
            if (active.isEmpty()) throw new IllegalStateException("趋势金额舍入校验失败");
            active.sort((a, b) -> {
                BigDecimal errorA = rawAmounts.get(a).subtract(amounts.get(a));
                BigDecimal errorB = rawAmounts.get(b).subtract(amounts.get(b));
                int comparison = direction > 0 ? errorB.compareTo(errorA) : errorA.compareTo(errorB);
                return comparison != 0 ? comparison
                        : direction > 0 ? Integer.compare(b, a) : Integer.compare(a, b);
            });
            for (int index : active) {
                amounts.set(index, amounts.get(index).add(cent));
                remainder = remainder.subtract(cent);
                if (remainder.signum() == 0) break;
            }
        }
    }

    private Map<String, Object> summaryOf(List<RentalOrder> orders, LocalDate start, LocalDate end,
                                          String attribution) {
        Agg done = new Agg();
        Agg flying = new Agg();
        int pendingCount = 0;
        for (RentalOrder order : orders) {
            if (OrderStatusRules.PENDING.equals(order.getStatus())) { pendingCount++; continue; }
            if (!isOfficial(order)) continue;
            Agg target = OrderStatusRules.COMPLETED.equals(order.getStatus()) ? done : flying;
            target.add(order, profitCalculator.calcOrderProfit(order),
                    inRangeWeight(order, start, end, attribution));
        }
        Agg all = new Agg();
        all.gmv = scale(done.gmv).add(scale(flying.gmv));
        all.profit = scale(done.profit).add(scale(flying.profit));
        all.count = done.count + flying.count;
        all.days = done.days + flying.days;
        all.benefitIncome=scale(done.benefitIncome).add(scale(flying.benefitIncome));
        all.benefitPlatformFee=scale(done.benefitPlatformFee).add(scale(flying.benefitPlatformFee));
        all.benefitPendingCount=done.benefitPendingCount+flying.benefitPendingCount;
        all.benefitPendingAmount=scale(done.benefitPendingAmount).add(scale(flying.benefitPendingAmount));

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("completed", done.toMap());
        summary.put("inflight", flying.toMap());
        summary.put("total", all.toMap());
        summary.put("pendingCount", pendingCount);
        summary.put("officialOrderCount", all.count);
        summary.put("completedRevenue", scale(done.gmv));
        summary.put("completedProfit", scale(done.profit));
        summary.put("inflightRevenue", scale(flying.gmv));
        summary.put("inflightProfit", scale(flying.profit));
        return summary;
    }

    private List<String> distinct(List<RentalOrder> orders, Function<RentalOrder, String> getter) {
        return orders.stream().map(getter).filter(StringUtils::hasText)
                .distinct().sorted().collect(Collectors.toList());
    }

    private static String blankAs(String value, String fallback) {
        return StringUtils.hasText(value) ? value.trim() : fallback;
    }

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static BigDecimal scale(BigDecimal value) {
        return nz(value).setScale(SCALE, RoundingMode.HALF_UP);
    }

    /** 返回百分比数值（85.30 表示 85.30%），除数为 0 时返回 0 */
    private static BigDecimal ratio(BigDecimal part, BigDecimal total) {
        if (total == null || total.compareTo(BigDecimal.ZERO) == 0) return BigDecimal.ZERO;
        return part.multiply(BigDecimal.valueOf(100))
                .divide(total, SCALE, RoundingMode.HALF_UP);
    }

    /** 一组订单的聚合结果 */
    private static final class Agg {
        private BigDecimal gmv = BigDecimal.ZERO;
        private BigDecimal profit = BigDecimal.ZERO;
        private BigDecimal benefitIncome=BigDecimal.ZERO, benefitPlatformFee=BigDecimal.ZERO, benefitPendingAmount=BigDecimal.ZERO;
        private int benefitPendingCount;
        private int count;
        private long days;

        /**
         * @param weight 该订单计入本桶的比例；start 口径恒为 1，accrual 口径是落在本桶的天数占比。
         *               权重为 0 表示这单在本桶没有租期，不计入单量。
         */
        void add(RentalOrder order, BigDecimal orderProfit, BigDecimal weight) {
            if (weight == null || weight.compareTo(BigDecimal.ZERO) <= 0) return;
            gmv = gmv.add(OrderAmounts.revenue(order).multiply(weight));
            profit = profit.add(nz(orderProfit).multiply(weight));
            benefitIncome=benefitIncome.add(OrderAmounts.benefitRevenue(order).multiply(weight));
            benefitPlatformFee=benefitPlatformFee.add(nz(order.getBenefitPlatformFee()).multiply(weight));
            if("PENDING".equals(order.getBenefitReviewStatus())) {benefitPendingCount++;benefitPendingAmount=benefitPendingAmount.add(OrderAmounts.benefitRevenue(order).multiply(weight));}
            // 摊分口径下，一张跨月单在它覆盖的每个月都算一次「活跃单」
            count++;
            long rentalDays = order.getRentalDays() == null ? 0 : order.getRentalDays();
            days += BigDecimal.valueOf(rentalDays).multiply(weight).setScale(0, RoundingMode.HALF_UP).longValue();
        }

        Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("gmv", scale(gmv));
            map.put("profit", scale(profit));
            map.put("orderCount", count);
            map.put("rentalDays", days);
            map.put("benefitIncome",scale(benefitIncome));map.put("benefitPlatformFee",scale(benefitPlatformFee));
            map.put("totalRevenue",scale(gmv).add(scale(benefitIncome)));
            map.put("benefitPendingCount",benefitPendingCount);map.put("benefitPendingAmount",scale(benefitPendingAmount));
            map.put("profitRate", ratio(profit, gmv.add(benefitIncome)));
            map.put("avgOrderValue", count == 0 ? BigDecimal.ZERO
                    : gmv.divide(BigDecimal.valueOf(count), SCALE, RoundingMode.HALF_UP));
            map.put("avgRentalDays", count == 0 ? BigDecimal.ZERO
                    : BigDecimal.valueOf(days).divide(BigDecimal.valueOf(count), 1, RoundingMode.HALF_UP));
            return map;
        }
    }
}
