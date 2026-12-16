package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.common.OrderAmounts;
import com.dji.common.OrderStatusRules;
import com.dji.common.EquipmentCostAmounts;
import com.dji.entity.CashFlow;
import com.dji.entity.Equipment;
import com.dji.entity.EquipmentSale;
import com.dji.entity.RentalOrder;
import com.dji.repository.CashFlowRepository;
import com.dji.repository.EquipmentRepository;
import com.dji.repository.EquipmentSaleRepository;
import com.dji.repository.RentalOrderRepository;
import com.dji.security.DataScope;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 工作台仪表盘服务。
 * <p>负责统计汇总、利润拆分、收入日历等所有 Dashboard 业务逻辑。
 *
 * <h3>利润口径（三层，互不替代）</h3>
 * <ol>
 *   <li><b>租赁利润</b>：仅 COMPLETED 订单利润（租金 + 配件费 − 快递 − 免押码费 − 平台费 − 推广费）</li>
 *   <li><b>经营利润</b>：租赁利润 + 资金流水净额（资金流水应只记「订单外」收支，避免与订单成本双重扣减）</li>
 *   <li><b>净总利润</b>：经营利润 − 机器采购总成本（投资回报视角，含固定资产占用）</li>
 * </ol>
 * 状态拆分：
 * <ul>
 *   <li>COMPLETED → 计入已结算利润</li>
 *   <li>CONFIRMED / SHIPPED / DELIVERED / RETURNING 等在途 → 待结算</li>
 *   <li>PENDING / CANCELLED → 不计入</li>
 * </ul>
 * </p>
 */
@Service
@RequiredArgsConstructor
public class DashboardService {

    @org.springframework.beans.factory.annotation.Autowired
    private PayrollAccountingService payrollAccounting;

    private final RentalOrderRepository rentalOrderRepository;
    private final EquipmentRepository equipmentRepository;
    private final EquipmentSaleRepository equipmentSaleRepository;
    private final CashFlowRepository cashFlowRepository;
    private final OrderProfitCalculator orderProfitCalculator;

    /**
     * 单笔订单利润 = 总租金 - 快递费 - 免押码服务费 - 平台软件服务费 - 推广费
     */
    public BigDecimal calcOrderProfit(RentalOrder o) {
        return orderProfitCalculator.calcOrderProfit(o);
    }

    /** 计算免押码服务费（根据所选免押平台费率） */
    public BigDecimal calcNiuniuCost(RentalOrder o) {
        return orderProfitCalculator.calcNiuniuCost(o);
    }

    /** 计算平台软件服务费（优先使用下单时冗余的费率） */
    public BigDecimal calcCashCost(RentalOrder o) {
        return orderProfitCalculator.calcCashCost(o);
    }

    /**
     * 获取仪表盘统计数据。
     * <p>字段约定：
     * <ul>
     *   <li>totalRentalProfit — 已结算租赁利润（仅订单）</li>
     *   <li>totalProfit — 经营利润 = 租赁利润 + 资金流水净额</li>
     *   <li>netTotalProfit — 净总利润 = 经营利润 − 机器总成本</li>
     *   <li>estimatedRentalProfit — 已结算租赁利润 + 全部已确认未完成订单的预计利润</li>
     *   <li>estimatedOperatingProfit — 已实现经营利润 + 待结算预计利润</li>
     *   <li>estimatedNetTotalProfit — 预计经营总利润 − 机器净成本；本人范围不扣全公司机器成本</li>
     *   <li>cfIncomeAll / cfExpenseAll / cfNetAll — 全量资金流水拆分</li>
     * </ul>
     * </p>
     */
    public Map<String, Object> getStats() {
        Map<String, Object> stats = new HashMap<>();

        LocalDate now = LocalDate.now();
        LocalDate monthStart = now.withDayOfMonth(1);
        LocalDate monthEnd = now.withDayOfMonth(now.lengthOfMonth());

        // ── 全量订单 ──
        List<RentalOrder> allOrders = queryAllOrders();

        // ── 利润拆分 ──
        List<RentalOrder> completed = filterByStatus(allOrders, "COMPLETED");
        List<RentalOrder> inflight = filterInflight(allOrders);

        BigDecimal totalRentalProfit = sumOrderProfit(completed);
        BigDecimal totalPending = sumOrderProfit(inflight);

        // ── 当月订单 ──
        List<RentalOrder> monthOrders = queryOrdersByDateRange(monthStart, monthEnd);
        List<RentalOrder> monthCompleted = filterByStatus(monthOrders, "COMPLETED");
        List<RentalOrder> monthPendingSet = filterInflight(monthOrders);

        BigDecimal monthlyRentalRevenue = sumOrderRevenue(monthCompleted);
        BigDecimal monthlyRevenuePending = sumOrderRevenue(monthPendingSet);
        BigDecimal monthlyRentalProfit = sumOrderProfit(monthCompleted);
        BigDecimal monthlyPendingSettlement = sumOrderProfit(monthPendingSet);

        // ── 设备统计 ──
        long availableDevices = countAvailableDevices();
        BigDecimal totalEquipmentCost = sumEquipmentCost();
        long rentedDevices = countRentedDevices();

        // ── 客户数 ──
        long totalCustomers = allOrders.stream()
                .map(RentalOrder::getCustomerMobile).filter(Objects::nonNull).distinct().count();

        // ── 待确认数 ──
        long pendingCount = allOrders.stream().filter(o -> "PENDING".equals(o.getStatus())).count();

        // ── 资金流动（订单外收支）──
        CashFlowSummary cfAll = queryCashFlowSummary(null, null);
        CashFlowSummary cfMonth = queryCashFlowSummary(monthStart, monthEnd);

        // 经营利润 = 租赁利润 + 资金流水净额
        boolean viewAll = DataScope.canViewAllOrders();
        PayrollAccountingService.Totals salary = viewAll && payrollAccounting != null ? payrollAccounting.totals() : new PayrollAccountingService.Totals();
        BigDecimal operatingProfit = totalRentalProfit.add(cfAll.net).subtract(salary.cost);
        // 净总利润：全量视角扣机器总成本；本人范围不扣全公司固定资产，避免误导
        BigDecimal netTotalProfit = viewAll
                ? operatingProfit.subtract(totalEquipmentCost)
                : operatingProfit;

        // 预计值独立于已实现口径；复用同一批订单及计算器，权益、费用和售出回收不重复累加。
        BigDecimal estimatedRentalProfit = totalRentalProfit.add(totalPending).setScale(3, RoundingMode.HALF_UP);
        BigDecimal estimatedOperatingProfit = operatingProfit.add(totalPending).setScale(3, RoundingMode.HALF_UP);
        BigDecimal estimatedNetTotalProfit = netTotalProfit.add(totalPending).setScale(3, RoundingMode.HALF_UP);

        // ── 组装返回 ──
        stats.put("currentMonth", now.getMonthValue());
        stats.put("dataScope", viewAll ? "all" : "mine");
        stats.put("totalSalaryCost", viewAll ? salary.cost : null);
        stats.put("salaryPaidAmount", viewAll ? salary.paid : null);
        stats.put("salaryUnpaidAmount", viewAll ? salary.unpaid : null);
        stats.put("lastSalaryMonth", viewAll ? salary.lastMonth : null);
        stats.put("totalOrders", (long) allOrders.size());
        stats.put("totalRentalProfit", totalRentalProfit);
        stats.put("totalPendingSettlement", totalPending);
        stats.put("totalProfit", operatingProfit);
        stats.put("netTotalProfit", netTotalProfit);
        stats.put("estimatedRentalProfit", estimatedRentalProfit);
        stats.put("estimatedOperatingProfit", estimatedOperatingProfit);
        stats.put("estimatedNetTotalProfit", estimatedNetTotalProfit);
        stats.put("monthlyOrders", (long) monthOrders.size());
        // 当月收入 = 已完成租金 + 当月资金入账（流水单独拆分字段可对照）
        stats.put("monthlyRevenue", monthlyRentalRevenue.add(sumBenefit(monthCompleted,false)).add(cfMonth.income));
        stats.put("monthlyBenefitIncome",sumBenefit(monthCompleted,false));stats.put("monthlyBenefitPlatformFee",sumBenefit(monthCompleted,true));
        stats.put("monthlyBenefitIncomePending",sumBenefit(monthPendingSet,false));
        stats.put("totalBenefitIncome",sumBenefit(completed,false));stats.put("totalBenefitPlatformFee",sumBenefit(completed,true));
        stats.put("inflightBenefitIncome",sumBenefit(inflight,false));
        List<RentalOrder> reviewOrders=allOrders.stream().filter(o -> "PENDING".equals(o.getBenefitReviewStatus())).collect(Collectors.toList());
        stats.put("benefitPendingCount",reviewOrders.size());stats.put("benefitPendingAmount",sumBenefit(reviewOrders,false));
        stats.put("monthlyRentalRevenue", monthlyRentalRevenue);
        stats.put("monthlyRevenuePending", monthlyRevenuePending.add(sumBenefit(monthPendingSet,false)));
        stats.put("monthlyProfit", monthlyRentalProfit.add(cfMonth.net));
        stats.put("monthlyRentalProfit", monthlyRentalProfit);
        stats.put("monthlyPendingSettlement", monthlyPendingSettlement);
        // 机器成本 / 可用设备：库存事实仍全量展示；本人范围下前端用 dataScope 隐藏「净总−机器」文案
        stats.put("totalEquipmentCost", totalEquipmentCost);
        stats.put("availableDevices", availableDevices);
        stats.put("rentedDevices", rentedDevices);
        stats.put("totalCustomers", totalCustomers);
        stats.put("pendingOrders", pendingCount);
        stats.put("cfIncomeAll", cfAll.income);
        stats.put("cfExpenseAll", cfAll.expense);
        stats.put("cfNetAll", cfAll.net);
        stats.put("cfIncomeMonth", cfMonth.income);
        stats.put("cfExpenseMonth", cfMonth.expense);
        stats.put("cfNetMonth", cfMonth.net);

        return stats;
    }

    /**
     * 最近订单（分页）。
     * @param current 页码（从1开始）
     * @param size    每页条数
     */
    public Map<String, Object> getRecentOrders(int current, int size) {
        LambdaQueryWrapper<RentalOrder> wrapper = ReportingLedgerScope.orders()
                .orderByDesc(RentalOrder::getCreateTime);
        com.baomidou.mybatisplus.extension.plugins.pagination.Page<RentalOrder> page =
                new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(current, size);
        page = rentalOrderRepository.selectPage(page, wrapper);
        Map<String, Object> result = new HashMap<>();
        result.put("records", page.getRecords());
        result.put("total", page.getTotal());
        result.put("current", page.getCurrent());
        result.put("size", page.getSize());
        return result;
    }

    /**
     * 收入日历数据。
     * @param start 起始日期（含），null 时默认 29 天前
     * @param end   截止日期（含），null 时默认今天
     * @return Map 包含 dates, values, profitValues, pendingValues, expenseValues,
     *         dailyProfitValues, monthTotalRevenue, monthTotalProfit, monthPendingRevenue,
     *         monthPendingProfit, monthEstRevenue, monthEstProfit, chartMonth
     */
    public Map<String, Object> getRevenueChart(LocalDate start, LocalDate end) {
        LocalDate now = LocalDate.now();
        if (start == null) start = now.minusDays(29);
        if (end == null) end = now;

        List<RentalOrder> orders = queryOrdersByDateRange(start, end);

        List<RentalOrder> completedOrders = filterByStatus(orders, "COMPLETED");
        List<RentalOrder> inflightOrders = filterInflight(orders);

        // 按天填充
        long daysBetween = java.time.temporal.ChronoUnit.DAYS.between(start, end) + 1;
        Map<String, BigDecimal> dailyOrderRevenue = initDailyMap(start, (int) daysBetween);
        Map<String, BigDecimal> dailyOrderProfit  = initDailyMap(start, (int) daysBetween);
        Map<String, BigDecimal> dailyPending       = initDailyMap(start, (int) daysBetween);
        Map<String, BigDecimal> dailyPendingProfit = initDailyMap(start, (int) daysBetween);
        Map<String, BigDecimal> dailyCfIncome      = initDailyMap(start, (int) daysBetween);
        Map<String, BigDecimal> dailyExpense       = initDailyMap(start, (int) daysBetween);

        // 已完成订单 → 收入 + 利润
        accumulateOrderToDaily(completedOrders, dailyOrderRevenue, dailyOrderProfit);
        BigDecimal chartOrderRevenue = sumMap(dailyOrderRevenue);
        BigDecimal chartOrderProfit  = sumMap(dailyOrderProfit);

        // 在途订单 → 待结算
        accumulateOrderToDaily(inflightOrders, dailyPending, dailyPendingProfit);
        BigDecimal chartPendingRevenue = sumMap(dailyPending);
        BigDecimal chartPendingProfit  = sumMap(dailyPendingProfit);

        // 资金流动
        accumulateCashFlowToDaily(start, end, dailyCfIncome, dailyExpense);
        BigDecimal chartCfIncome  = sumMap(dailyCfIncome);
        BigDecimal chartCfExpense = sumMap(dailyExpense);

        // 组装数组
        List<String> dateList = new ArrayList<>(dailyOrderRevenue.keySet());
        List<BigDecimal> incomeList  = new ArrayList<>();
        List<BigDecimal> pendingList = new ArrayList<>();
        List<BigDecimal> expenseList = new ArrayList<>();
        List<BigDecimal> profitList  = new ArrayList<>();
        List<BigDecimal> totalList   = new ArrayList<>();
        for (String d : dateList) {
            BigDecimal inc = dailyOrderRevenue.get(d).add(dailyCfIncome.get(d)).setScale(3, RoundingMode.HALF_UP);
            BigDecimal pen = dailyPending.get(d).setScale(3, RoundingMode.HALF_UP);
            BigDecimal exp = dailyExpense.get(d).setScale(3, RoundingMode.HALF_UP);
            BigDecimal pro = dailyOrderProfit.get(d).add(dailyCfIncome.get(d))
                    .subtract(dailyExpense.get(d)).setScale(3, RoundingMode.HALF_UP);
            incomeList.add(inc);
            pendingList.add(pen);
            expenseList.add(exp);
            profitList.add(pro);
            totalList.add(inc.add(pen));
        }

        // 6 项汇总
        BigDecimal monthTotalRevenue   = chartOrderRevenue.add(chartCfIncome);
        BigDecimal monthTotalProfit    = chartOrderProfit.add(chartCfIncome).subtract(chartCfExpense);
        BigDecimal monthPendingRevenue = chartPendingRevenue;
        BigDecimal monthPendingProfit  = chartPendingProfit;
        BigDecimal monthEstRevenue     = monthTotalRevenue.add(chartPendingRevenue);
        BigDecimal monthEstProfit      = monthTotalProfit.add(chartPendingProfit);

        Map<String, Object> result = new HashMap<>();
        result.put("dates", dateList);
        result.put("values", totalList);
        result.put("profitValues", incomeList);
        result.put("pendingValues", pendingList);
        result.put("expenseValues", expenseList);
        result.put("dailyProfitValues", profitList);
        result.put("monthTotalRevenue", monthTotalRevenue);
        result.put("monthBenefitIncome",sumBenefit(completedOrders,false));result.put("monthBenefitPlatformFee",sumBenefit(completedOrders,true));
        result.put("monthBenefitIncomePending",sumBenefit(inflightOrders,false));
        result.put("monthTotalProfit", monthTotalProfit);
        result.put("monthPendingRevenue", monthPendingRevenue);
        result.put("monthPendingProfit", monthPendingProfit);
        result.put("monthEstRevenue", monthEstRevenue);
        result.put("monthEstProfit", monthEstProfit);
        result.put("chartMonth", now.getMonthValue());

        return result;
    }

    // ═══════════════════════════════════════════════
    //  内部数据查询
    // ═══════════════════════════════════════════════

    private List<RentalOrder> queryAllOrders() {
        return rentalOrderRepository.selectList(ReportingLedgerScope.orders());
    }

    private List<RentalOrder> queryOrdersByDateRange(LocalDate start, LocalDate end) {
        LambdaQueryWrapper<RentalOrder> w = ReportingLedgerScope.orders()
                .ge(RentalOrder::getStartDate, start)
                .le(RentalOrder::getStartDate, end);
        return rentalOrderRepository.selectList(w);
    }

    private CashFlowSummary queryCashFlowSummary(LocalDate start, LocalDate end) {
        List<CashFlow> list = ReportingLedgerScope.recognizedCash(cashFlowRepository, payrollAccounting,
                ReportingLedgerScope.cash(start, end));
        BigDecimal income = list.stream().filter(c -> c.getType() != null && c.getType() == 1)
                .map(c -> c.getAmount() != null ? c.getAmount() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(3, RoundingMode.HALF_UP);
        BigDecimal expense = list.stream().filter(c -> c.getType() != null && c.getType() == 2)
                .map(c -> c.getAmount() != null ? c.getAmount() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(3, RoundingMode.HALF_UP);
        return new CashFlowSummary(income, expense, income.subtract(expense));
    }

    private long countAvailableDevices() {
        LambdaQueryWrapper<Equipment> w = new LambdaQueryWrapper<>();
        w.eq(Equipment::getDeleteStatus, 0).eq(Equipment::getStatus, "AVAILABLE");
        try (com.dji.sync.SyncTargetContext.Scope ignored = com.dji.sync.SyncTargetContext.operational()) {
            return equipmentRepository.selectCount(w);
        }
    }

    private BigDecimal sumEquipmentCost() {
        LambdaQueryWrapper<Equipment> w = new LambdaQueryWrapper<>();
        w.eq(Equipment::getDeleteStatus, 0).ne(Equipment::getStatus, "SOLD");
        BigDecimal inventoryCost = equipmentRepository.selectList(w).stream()
                .map(Equipment::getPrice).filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal soldResidualCost = equipmentSaleRepository.selectList(
                        new LambdaQueryWrapper<EquipmentSale>().eq(EquipmentSale::getDeleteStatus, false)).stream()
                .filter(sale -> sale.getPurchasePriceSnapshot() != null && sale.getSalePrice() != null)
                .map(sale -> EquipmentCostAmounts.netCost(sale.getPurchasePriceSnapshot(), sale.getSalePrice()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return inventoryCost.add(soldResidualCost).setScale(3, RoundingMode.HALF_UP);
    }

    /**
     * 在租设备数 = 直接读取设备档案 status='RENTED' 的数量。
     */
    private long countRentedDevices() {
        LambdaQueryWrapper<Equipment> w = new LambdaQueryWrapper<>();
        w.eq(Equipment::getDeleteStatus, 0).eq(Equipment::getStatus, "RENTED");
        try (com.dji.sync.SyncTargetContext.Scope ignored = com.dji.sync.SyncTargetContext.operational()) {
            return equipmentRepository.selectCount(w);
        }
    }

    // ═══════════════════════════════════════════════
    //  过滤/聚合工具
    // ═══════════════════════════════════════════════

    private List<RentalOrder> filterByStatus(List<RentalOrder> orders, String status) {
        return orders.stream().filter(o -> status.equals(o.getStatus())).collect(Collectors.toList());
    }

    private List<RentalOrder> filterInflight(List<RentalOrder> orders) {
        return orders.stream()
                .filter(o -> OrderStatusRules.isInflight(o.getStatus()))
                .collect(Collectors.toList());
    }

    private BigDecimal sumBenefit(List<RentalOrder> orders,boolean fee) {
        return orders.stream().map(o->fee?OrderAmounts.nvl(o.getBenefitPlatformFee()):OrderAmounts.benefitRevenue(o))
                .reduce(BigDecimal.ZERO,BigDecimal::add).setScale(3,RoundingMode.HALF_UP);
    }
    private BigDecimal sumOrderProfit(List<RentalOrder> orders) {
        return orders.stream().map(orderProfitCalculator::calcOrderProfit).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(3, RoundingMode.HALF_UP);
    }

    /** 订单实收 = 租金 + 配件费；保留调用方现有 API 字段名以兼容前端。 */
    private BigDecimal sumOrderRevenue(List<RentalOrder> orders) {
        return orders.stream()
                .map(OrderAmounts::revenue)
                .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(3, RoundingMode.HALF_UP);
    }

    private Map<String, BigDecimal> initDailyMap(LocalDate start, int days) {
        Map<String, BigDecimal> map = new TreeMap<>();
        for (int i = 0; i < days; i++) {
            map.put(start.plusDays(i).toString(), BigDecimal.ZERO);
        }
        return map;
    }

    private void accumulateOrderToDaily(List<RentalOrder> orders,
                                        Map<String, BigDecimal> revenueMap,
                                        Map<String, BigDecimal> profitMap) {
        for (RentalOrder o : orders) {
            if (o.getStartDate() == null) continue;
            String dk = o.getStartDate().toString();
            revenueMap.merge(dk, OrderAmounts.totalRevenue(o), BigDecimal::add);
            profitMap.merge(dk, orderProfitCalculator.calcOrderProfit(o).setScale(3, RoundingMode.HALF_UP), BigDecimal::add);
        }
    }

    private void accumulateCashFlowToDaily(LocalDate start, LocalDate end,
                                           Map<String, BigDecimal> incomeMap,
                                           Map<String, BigDecimal> expenseMap) {
        for (CashFlow cf : ReportingLedgerScope.recognizedCash(cashFlowRepository, payrollAccounting,
                ReportingLedgerScope.cash(start, end))) {
            if (cf.getOccurTime() == null) continue;
            BigDecimal amount = cf.getAmount() != null ? cf.getAmount() : BigDecimal.ZERO;
            String dk = cf.getOccurTime().toLocalDate().toString();
            if (cf.getType() != null && cf.getType() == 1) {
                incomeMap.merge(dk, amount, BigDecimal::add);
            } else if (cf.getType() != null && cf.getType() == 2) {
                expenseMap.merge(dk, amount, BigDecimal::add);
            }
        }
    }

    private BigDecimal sumMap(Map<String, BigDecimal> map) {
        return map.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add).setScale(3, RoundingMode.HALF_UP);
    }

    /** 内部资金汇总载体 */
    private static class CashFlowSummary {
        final BigDecimal income, expense, net;
        CashFlowSummary(BigDecimal income, BigDecimal expense, BigDecimal net) {
            this.income = income; this.expense = expense; this.net = net;
        }
    }
}
