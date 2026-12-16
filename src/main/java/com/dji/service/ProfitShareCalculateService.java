package com.dji.service;

import com.dji.common.OrderProfitBreakdown;
import com.dji.common.OrderAmounts;
import com.dji.entity.CashFlow;
import com.dji.entity.LegacyHistorySettlementArchive;
import com.dji.repository.LegacyHistorySettlementArchiveRepository;
import com.dji.security.SecurityUtils;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.dji.entity.ProfitShareMember;
import com.dji.entity.ProfitShareSettlement;
import com.dji.entity.Platform;
import com.dji.entity.DepositPlatform;
import com.dji.entity.RentalOrder;
import com.dji.entity.User;
import com.dji.repository.CashFlowRepository;
import com.dji.repository.ProfitShareMemberRepository;
import com.dji.repository.ProfitShareSettlementRepository;
import com.dji.repository.RentalOrderRepository;
import com.dji.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.transaction.annotation.Transactional;

/**
 * 分账计算服务
 *
 * 收入：订单实收（租金 + 配件费，按 incomeUserId 归属，fallback 创建人）
 * 成本：
 *   - 快递费：sendCost（按 expressUserId 归属）
 *   - 免押码成本：订单价 × 所选免押平台费率（按 depositFeeUserId 归属）
 *   - 平台软件服务费：根据平台手续费率计算（按 softwareFeeUserId 归属）
 *   - 资金出账：CashFlow type=2（按 createUser 归属）
 * 成本归属：根据订单的成本绑定字段，未绑定时 fallback 到创建人
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProfitShareCalculateService {
    @org.springframework.beans.factory.annotation.Autowired
    private PayrollAccountingService payrollAccounting;

    private final ProfitShareMemberRepository profitShareMemberRepository;
    private final RentalOrderRepository rentalOrderRepository;
    private final CashFlowRepository cashFlowRepository;
    private final UserRepository userRepository;
    private final ProfitShareSettlementRepository settlementRepository;
    private final LegacyHistorySettlementArchiveRepository archives;
    private final ObjectMapper objectMapper;
    private final PlatformService platformService;
    private final DepositPlatformService depositPlatformService;
    private final OrderProfitCalculator orderProfitCalculator;

    public List<ProfitShareMember> getMembers(Long groupId) {
        return profitShareMemberRepository.findByGroupId(groupId);
    }

    public ProfitShareSettlement getSettlement(Long groupId, String month) {
        return settlementRepository.findByGroupAndMonth(groupId, month);
    }

    @Transactional(rollbackFor = Exception.class)
    public void saveMembers(Long groupId, List<ProfitShareMember> members) {
        profitShareMemberRepository.delete(new LambdaQueryWrapper<ProfitShareMember>()
                .eq(ProfitShareMember::getGroupId, groupId));
        for (ProfitShareMember m : members) {
            m.setId(null);
            m.setGroupId(groupId);
            profitShareMemberRepository.insert(m);
        }
    }

    public Map<String, Object> calculate(Long groupId, String month) {
        ProfitShareSettlement cached = getSettlement(groupId, month);
        boolean nativeSettled = cached != null && "SETTLED".equals(cached.getStatus());
        boolean archiveAccess = canViewArchives();
        if (archiveAccess) {
            List<LegacyHistorySettlementArchive> historical = archives.findSettledByMonth(month);
            if (!historical.isEmpty()) {
                // Same ledger month may have separate frozen results from unrelated original groups.
                List<Map<String,Object>> records = new ArrayList<>();
                if (nativeSettled) {
                    records.add(frozenRecord("local:" + cached.getId(), String.valueOf(groupId),
                            settlementRepository.findGroupName(groupId), cached.getSettleTime(), cached.getResultData(), false, null));
                }
                for (LegacyHistorySettlementArchive row : historical) {
                    records.add(frozenRecord("archive:" + row.getId(), row.getSourceGroupId(),
                            row.getSourceGroupName(), row.getSettleTime(), row.getResultData(),
                            Boolean.TRUE.equals(row.getMissingDetail()), row.getMissingReason()));
                }
                Map<String,Object> view = new LinkedHashMap<>();
                view.put("month", month);
                view.put("status", "SETTLED");
                view.put("settledRecords", records);
                return view;
            }
        }
        if (nativeSettled) {
            Map<String,Object> result = readSnapshot(cached.getResultData());
            if (result == null) throw new IllegalArgumentException("已结算快照缺失或解析失败，请核对历史记录");
            return result;
        }
        if (!archiveAccess && archives.hasSettledMonth(month)) {
            throw new IllegalArgumentException("本月暂无可查看的分账明细");
        }

        // 1. 获取分账组成员
        List<ProfitShareMember> members = profitShareMemberRepository.findByGroupId(groupId);
        if (members == null || members.isEmpty()) {
            throw new IllegalArgumentException("分账组没有成员");
        }
        // 校验比例之和=1
        BigDecimal totalCostRatio = BigDecimal.ZERO;
        BigDecimal totalProfitRatio = BigDecimal.ZERO;
        for (ProfitShareMember m : members) {
            totalCostRatio = totalCostRatio.add(m.getCostRatio());
            totalProfitRatio = totalProfitRatio.add(m.getProfitRatio());
        }
        if (totalCostRatio.compareTo(BigDecimal.ONE) != 0) {
            throw new IllegalArgumentException("成本比例之和必须等于1，当前为：" + totalCostRatio);
        }
        if (totalProfitRatio.compareTo(BigDecimal.ONE) != 0) {
            throw new IllegalArgumentException("利润比例之和必须等于1，当前为：" + totalProfitRatio);
        }

        // 2. 查询该月所有已完成/归还中的订单
        List<RentalOrder> orders = rentalOrderRepository.findByCreateMonth(month);

        // 3. 查询该月所有资金流动
        java.util.Set<Long> salaryProofIds = payrollAccounting == null ? Collections.emptySet() : payrollAccounting.proofIds();
        List<CashFlow> cashFlows = cashFlowRepository.findByMonth(month).stream().filter(cf -> !salaryProofIds.contains(cf.getId())).collect(java.util.stream.Collectors.toList());
        PayrollAccountingService.Totals salary = payrollAccounting == null ? new PayrollAccountingService.Totals() : payrollAccounting.month(month);
        Map<Long,BigDecimal> salaryByUser = payrollAccounting == null ? Collections.emptyMap() : payrollAccounting.paidByUser(month);

        // 构建 userId → 用户名 映射
        Map<Long, String> userNameMap = new HashMap<>();
        // 收集所有相关 userId（订单创建人 + 绑定人 + 资金流动）
        Set<Long> allUserIds = new HashSet<>();
        for (RentalOrder o : orders) {
            if (o.getCreateUser() != null) allUserIds.add(o.getCreateUser());
            if(o.getBenefitIncomeUserId()!=null)allUserIds.add(o.getBenefitIncomeUserId());
            if(o.getBenefitFeeUserId()!=null)allUserIds.add(o.getBenefitFeeUserId());
            if (o.getIncomeUserId() != null) allUserIds.add(o.getIncomeUserId());
            if (o.getExpressUserId() != null) allUserIds.add(o.getExpressUserId());
            if (o.getSoftwareFeeUserId() != null) allUserIds.add(o.getSoftwareFeeUserId());
            if (o.getDepositFeeUserId() != null) allUserIds.add(o.getDepositFeeUserId());
        }
        for (CashFlow cf : cashFlows) { if (cf.getCreateUser() != null) allUserIds.add(cf.getCreateUser()); }
        if (!allUserIds.isEmpty()) {
            List<User> users = userRepository.selectBatchIds(allUserIds);
            for (User u : users) {
                userNameMap.put(u.getId(), u.getName() != null ? u.getName() : u.getUsername());
            }
        }

        // 4. 按创建人汇总
        Map<Long, BigDecimal> benefitIncomeByUser=new HashMap<>(),benefitFeeByUser=new HashMap<>();
        Map<Long, BigDecimal> incomeByUser = new HashMap<>();   // 订单收入（按创建人）
        Map<Long, BigDecimal> flowIncomeByUser = new HashMap<>(); // 资金入账（按创建人归属）
        Map<Long, BigDecimal> expressCostByUser = new HashMap<>();
        Map<Long, BigDecimal> niuniuCostByUser = new HashMap<>();
        Map<Long, BigDecimal> cashCostByUser = new HashMap<>();
        Map<Long, BigDecimal> promoterCostByUser = new HashMap<>();
        Map<Long, BigDecimal> flowCostByUser = new HashMap<>();
        List<Map<String, Object>> orderDetails = new ArrayList<>();
        List<Map<String, Object>> costDetails = new ArrayList<>();

        BigDecimal totalBenefitIncome=BigDecimal.ZERO, totalBenefitPlatformFee=BigDecimal.ZERO;
        BigDecimal totalIncome = BigDecimal.ZERO;   // 订单总收入
        BigDecimal totalFlowIncome = BigDecimal.ZERO; // 资金入账总额
        BigDecimal totalExpressCost = BigDecimal.ZERO;
        BigDecimal totalNiuniuCost = BigDecimal.ZERO;
        BigDecimal totalCashCost = BigDecimal.ZERO;
        BigDecimal totalPromoterCost = BigDecimal.ZERO;
        BigDecimal totalFlowCost = BigDecimal.ZERO;

        // 逐个订单拆解成本
        for (RentalOrder order : orders) {
            Long creatorId = order.getCreateUser();
            if (creatorId == null) continue;

            // 成本绑定：取绑定用户，未绑定则 fallback 到创建人
            Long incomeUser = order.getIncomeUserId() != null ? order.getIncomeUserId() : creatorId;
            Long expressUser = order.getExpressUserId() != null ? order.getExpressUserId() : creatorId;
            Long depositFeeUser = order.getDepositFeeUserId() != null ? order.getDepositFeeUserId() : creatorId;
            Long softwareFeeUser = order.getSoftwareFeeUserId() != null ? order.getSoftwareFeeUserId() : creatorId;

            // 与订单利润、经营分析统一：配件收入也是订单实收的一部分。
            BigDecimal fee = OrderAmounts.revenue(order).setScale(3, RoundingMode.HALF_UP);
            BigDecimal depositAmt = nvl(order.getDepositAmount()).setScale(3, RoundingMode.HALF_UP);
            OrderProfitBreakdown profit = orderProfitCalculator.calculate(order);
            BigDecimal sendCost = profit.getSendCost();
            BigDecimal niuniuCost = profit.getNiuniuCost();
            BigDecimal cashCost = profit.getCashCost();
            BigDecimal depositRate = profit.getDepositFeeRate();
            BigDecimal feeRate = profit.getPlatformFeeRate();
            BigDecimal promoterCommission = profit.getPromoterCommission();
            BigDecimal orderProfit = profit.getOrderProfit();

            // 收入（按 binding 归属）
            incomeByUser.merge(incomeUser, fee, BigDecimal::add);
            totalIncome = totalIncome.add(fee);
            BigDecimal benefitIncome=profit.getBenefitIncome(),benefitFee=profit.getBenefitPlatformFee();
            if(benefitIncome.signum()!=0||benefitFee.signum()!=0) {
                if(order.getBenefitIncomeUserId()==null||order.getBenefitFeeUserId()==null) throw new IllegalStateException("权益费用归属缺失，请先核验权益关联");
                benefitIncomeByUser.merge(order.getBenefitIncomeUserId(),benefitIncome,BigDecimal::add);
                incomeByUser.merge(order.getBenefitIncomeUserId(),benefitIncome,BigDecimal::add);
                benefitFeeByUser.merge(order.getBenefitFeeUserId(),benefitFee,BigDecimal::add);
                totalIncome=totalIncome.add(benefitIncome);totalBenefitIncome=totalBenefitIncome.add(benefitIncome);totalBenefitPlatformFee=totalBenefitPlatformFee.add(benefitFee);
            }

            // 快递费
            if (sendCost.compareTo(BigDecimal.ZERO) > 0) {
                expressCostByUser.merge(expressUser, sendCost, BigDecimal::add);
                totalExpressCost = totalExpressCost.add(sendCost);
            }

            // 免押码服务费
            if (niuniuCost.compareTo(BigDecimal.ZERO) > 0) {
                niuniuCostByUser.merge(depositFeeUser, niuniuCost, BigDecimal::add);
                totalNiuniuCost = totalNiuniuCost.add(niuniuCost);
            }

            // 平台软件服务费
            String platformName = order.getPlatformName();
            if (platformName == null && order.getPlatformId() != null) {
                Platform p = platformService.getById(order.getPlatformId());
                platformName = p != null ? p.getName() : null;
            } else if (platformName == null) {
                Platform def = platformService.findDefault();
                platformName = def != null ? def.getName() : null;
            }
            if (cashCost.compareTo(BigDecimal.ZERO) > 0) {
                cashCostByUser.merge(softwareFeeUser, cashCost, BigDecimal::add);
                totalCashCost = totalCashCost.add(cashCost);
            }

            // 推广员佣金
            Long promoterCommissionUser = order.getPromoterCommissionUserId();
            if (promoterCommission.compareTo(BigDecimal.ZERO) > 0 && promoterCommissionUser != null) {
                promoterCostByUser.merge(promoterCommissionUser, promoterCommission, BigDecimal::add);
            }
            if (promoterCommission.compareTo(BigDecimal.ZERO) > 0) {
                totalPromoterCost = totalPromoterCost.add(promoterCommission);
            }

            // 本单服务费合计
            BigDecimal depositCost = niuniuCost.add(cashCost);

            // 订单明细
            Map<String, Object> detail = new HashMap<>();
            detail.put("orderNo", order.getOrderNo());
            detail.put("customerName", order.getCustomerName());
            detail.put("equipmentName", order.getEquipmentName());
            detail.put("creatorId", creatorId);
            detail.put("creatorName", userNameMap.getOrDefault(creatorId, String.valueOf(creatorId)));
            detail.put("income", fee.add(benefitIncome));detail.put("rentalIncome",fee);
            detail.put("benefitIncome",benefitIncome);detail.put("benefitPlatformFee",benefitFee);detail.put("benefitOrderNo",order.getBenefitOrderNo());detail.put("benefitReviewStatus",order.getBenefitReviewStatus());
            detail.put("benefitIncomeUserName",userNameMap.get(order.getBenefitIncomeUserId()));detail.put("benefitFeeUserName",userNameMap.get(order.getBenefitFeeUserId()));
            detail.put("sendCost", sendCost);
            String depositPlatformName = order.getDepositPlatformName();
            if (depositPlatformName == null && order.getDepositPlatformId() != null) {
                DepositPlatform dp = depositPlatformService.getById(order.getDepositPlatformId());
                if (dp != null) depositPlatformName = dp.getName();
            }
            detail.put("depositPlatformName", depositPlatformName);
            detail.put("depositPlatformMerchantId", order.getDepositPlatformMerchantId());
            detail.put("depositPlatformMerchantName", order.getDepositPlatformMerchantName());
            detail.put("depositAmount", depositAmt);
            detail.put("niuniuCost", niuniuCost);     // 押金服务费
            detail.put("depositFeeRate", depositRate); // 押金费率
            detail.put("cashCost", cashCost);         // 软件服务费（闲鱼）
            detail.put("feeRate", feeRate);           // 平台手续费率
            detail.put("platformName", platformName); // 平台名称
            detail.put("platformMerchantId", order.getPlatformMerchantId());
            detail.put("platformMerchantName", order.getPlatformMerchantName());
            detail.put("status", order.getStatus());
            detail.put("depositCost", depositCost);   // 服务费合计
            detail.put("promoterCommission", promoterCommission);
            detail.put("promoterName", order.getPromoterName());
            detail.put("promoterCommissionRate", order.getPromoterCommissionRate());
            detail.put("orderProfit", orderProfit);
            // 成本绑定信息
            detail.put("incomeUserId", incomeUser);
            detail.put("incomeUserName", userNameMap.getOrDefault(incomeUser, String.valueOf(incomeUser)));
            detail.put("expressUserId", expressUser);
            detail.put("expressUserName", userNameMap.getOrDefault(expressUser, String.valueOf(expressUser)));
            detail.put("depositFeeUserId", depositFeeUser);
            detail.put("depositFeeUserName", userNameMap.getOrDefault(depositFeeUser, String.valueOf(depositFeeUser)));
            detail.put("softwareFeeUserId", softwareFeeUser);
            detail.put("softwareFeeUserName", userNameMap.getOrDefault(softwareFeeUser, String.valueOf(softwareFeeUser)));
            detail.put("promoterCommissionUserName", userNameMap.getOrDefault(promoterCommissionUser, String.valueOf(promoterCommissionUser)));
            orderDetails.add(detail);

            // Reporting is read-only; writing an unlocked snapshot here can overwrite concurrent benefit reconciliation.
        }

        // 资金流水
        for (CashFlow cf : cashFlows) {
            Long creatorId = cf.getCreateUser();
            if (creatorId == null) continue;

            BigDecimal amount = nvl(cf.getAmount()).setScale(3, RoundingMode.HALF_UP);
            if (cf.getType() == 1) {
                // 资金入账：归属创建人（最终要按利润比例分给其他人）
                flowIncomeByUser.merge(creatorId, amount, BigDecimal::add);
                totalFlowIncome = totalFlowIncome.add(amount);
            } else {
                // 资金出账：归属创建人成本
                flowCostByUser.merge(creatorId, amount, BigDecimal::add);
                totalFlowCost = totalFlowCost.add(amount);
            }

            Map<String, Object> detail = new HashMap<>();
            detail.put("type", cf.getType() == 1 ? "资金入账" : "资金出账");
            detail.put("creatorId", creatorId);
            detail.put("creatorName", userNameMap.getOrDefault(creatorId, String.valueOf(creatorId)));
            detail.put("amount", amount);
            detail.put("description", cf.getDescription());
            detail.put("occurTime", cf.getOccurTime());
            costDetails.add(detail);
        }

        // 5. 汇总（总利润 = 订单收入 + 资金入账 - 所有成本）
        BigDecimal grandTotalIncome = totalIncome.add(totalFlowIncome);
        BigDecimal totalCost = totalExpressCost.add(totalNiuniuCost).add(totalCashCost).add(totalPromoterCost).add(totalFlowCost).add(totalBenefitPlatformFee).add(salary.cost);
        BigDecimal pureProfit = grandTotalIncome.subtract(totalCost);

        // 6. 计算每个成员分账
        List<Map<String, Object>> memberResults = new ArrayList<>();
        for (ProfitShareMember member : members) {
            Long userId = member.getUserId();

            BigDecimal myOrderIncome = incomeByUser.getOrDefault(userId, BigDecimal.ZERO);
            BigDecimal myFlowIncome = flowIncomeByUser.getOrDefault(userId, BigDecimal.ZERO);
            BigDecimal myExpress = expressCostByUser.getOrDefault(userId, BigDecimal.ZERO);
            BigDecimal myNiuniu = niuniuCostByUser.getOrDefault(userId, BigDecimal.ZERO);
            BigDecimal myCash = cashCostByUser.getOrDefault(userId, BigDecimal.ZERO);
            BigDecimal myPromoter = promoterCostByUser.getOrDefault(userId, BigDecimal.ZERO);
            BigDecimal myFlowCost = flowCostByUser.getOrDefault(userId, BigDecimal.ZERO);
            BigDecimal myBenefitFee=benefitFeeByUser.getOrDefault(userId,BigDecimal.ZERO);
            BigDecimal mySalary = salaryByUser.getOrDefault(userId, BigDecimal.ZERO);
            BigDecimal myActualCost = myExpress.add(myNiuniu).add(myCash).add(myPromoter).add(myFlowCost).add(myBenefitFee).add(mySalary);

            // 按成本比例应承担
            BigDecimal myShouldCost = totalCost.multiply(member.getCostRatio()).setScale(3, RoundingMode.HALF_UP);
            BigDecimal overpay = myActualCost.subtract(myShouldCost);

            // 按利润比例分纯利润（负利润正常分配）
            BigDecimal myProfitShare = pureProfit.multiply(member.getProfitRatio()).setScale(3, RoundingMode.HALF_UP);

            // 本人到账金额 = 订单收入 + 资金入账 - 实际成本
            BigDecimal flowSettlement = myOrderIncome.add(myFlowIncome).subtract(myActualCost).setScale(3, RoundingMode.HALF_UP);

            // 需分出金额 = 利润分成 - 本人到账金额
            BigDecimal myFinal = myProfitShare.subtract(flowSettlement).setScale(3, RoundingMode.HALF_UP);

            Map<String, Object> result = new HashMap<>();
            result.put("userId", userId);
            result.put("userName", member.getUserName());
            result.put("costRatio", member.getCostRatio());
            result.put("profitRatio", member.getProfitRatio());
            result.put("myOrderIncome", myOrderIncome);
            result.put("myFlowIncome", myFlowIncome);
            result.put("myExpress", myExpress);
            result.put("myNiuniu", myNiuniu);
            result.put("myCash", myCash);result.put("myBenefitFee",myBenefitFee);result.put("myBenefitIncome",benefitIncomeByUser.getOrDefault(userId,BigDecimal.ZERO));
            result.put("myPromoter", myPromoter);
            result.put("myFlowCost", myFlowCost);
            result.put("myActualCost", myActualCost);
            result.put("mySalaryPaid", mySalary.setScale(3));
            result.put("myProfitShare", myProfitShare);
            result.put("flowSettlement", flowSettlement);
            result.put("finalAmount", myFinal);

            memberResults.add(result);
        }
        Map<String, Object> summary = new HashMap<>();
        summary.put("month", month);
        summary.put("totalIncome", totalIncome);summary.put("totalRentalIncome",totalIncome.subtract(totalBenefitIncome));
        summary.put("totalBenefitIncome",totalBenefitIncome);summary.put("totalBenefitPlatformFee",totalBenefitPlatformFee);
        summary.put("totalFlowIncome", totalFlowIncome);
        summary.put("grandTotalIncome", grandTotalIncome);
        summary.put("totalExpressCost", totalExpressCost);
        summary.put("totalNiuniuCost", totalNiuniuCost);
        summary.put("totalCashCost", totalCashCost);
        summary.put("totalPromoterCost", totalPromoterCost);
        summary.put("totalFlowCost", totalFlowCost);
        summary.put("totalCost", totalCost);
        summary.put("pureProfit", pureProfit);
        summary.put("totalSalaryCost", salary.cost);
        summary.put("salaryPaidAmount", salary.paid);
        summary.put("salaryUnpaidAmount", salary.unpaid);
        summary.put("salaryConfirmed", salary.confirmed);
        summary.put("payrollVersion", salary.version);
        summary.put("settlementBlockedReason", payrollAccounting == null ? null : payrollAccounting.blockedReason(month));
        summary.put("orderCount", orders.size());
        summary.put("cashFlowCount", cashFlows.size());
        summary.put("orderDetails", orderDetails);
        summary.put("costDetails", costDetails);
        summary.put("members", memberResults);

        return summary;
    }

    // Match the original history page's permission and role checks.
    private boolean canViewArchives() {
        return SecurityUtils.isAdmin() && SecurityUtils.hasPermission("profit-share:list");
    }

    private Map<String,Object> readSnapshot(String raw) {
        if (raw == null) return null;
        try {
            return objectMapper.readerFor(Map.class).with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readValue(raw);
        } catch (java.io.IOException ex) {
            return null; // No fallback to live accounting for frozen or damaged statements.
        }
    }

    private Map<String,Object> frozenRecord(String id, String groupId, String groupName,
                                            java.time.LocalDateTime settledAt, String raw, boolean markedMissing, String storedReason) {
        Map<String,Object> snapshot = readSnapshot(raw);
        Map<String,Object> record = new LinkedHashMap<>();
        record.put("id", id);
        record.put("groupId", groupId);
        record.put("groupName", groupName);
        record.put("settledAt", settledAt);
        // The importer flags partial records too. Keep surviving totals even if detailed rows are missing.
        boolean noPayload = raw == null || raw.trim().isEmpty() || "null".equals(raw.trim());
        String detailState = snapshot != null ? (markedMissing ? "PARTIAL" : "AVAILABLE")
                : (noPayload ? "MISSING" : "INVALID");
        record.put("detailState", detailState);
        record.put("missingDetail", markedMissing || snapshot == null);
        record.put("missingReason", "INVALID".equals(detailState) ? "结算快照不是有效的结果对象" : storedReason);
        record.put("resultData", snapshot);
        return record;
    }

    public List<Map<String, Object>> getAvailableMonths(Long groupId) {
        Set<String> allMonths = new TreeSet<>(Collections.reverseOrder());
        allMonths.addAll(rentalOrderRepository.findDistinctMonths());
        allMonths.addAll(cashFlowRepository.findDistinctMonths());
        if (payrollAccounting != null) allMonths.addAll(payrollAccounting.months());

        Set<String> localSettled = new HashSet<>(settlementRepository.findSettledMonths(groupId));
        Set<String> archived = new HashSet<>(archives.findSettledMonths());
        allMonths.addAll(localSettled);
        boolean archiveAccess = canViewArchives();
        if (archiveAccess) allMonths.addAll(archived);

        LocalDate now = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
        String currentMonth = java.time.YearMonth.from(now).toString();
        List<Map<String, Object>> result = new ArrayList<>();
        for (String month : allMonths) {
            Map<String, Object> item = new HashMap<>();
            item.put("month", month);
            item.put("payrollBlockedReason", null);
            if (localSettled.contains(month) || (archiveAccess && archived.contains(month))) {
                item.put("status", "SETTLED");
            } else if (archived.contains(month)) {
                // Non-admins see no archive-only months, amounts or source groups.
                item.put("status", "NOT_BILLABLE");
            } else {
                String blocked = payrollAccounting == null ? null : payrollAccounting.blockedReason(month);
                item.put("payrollBlockedReason", blocked);
                boolean unavailable = month.compareTo(currentMonth) >= 0 || blocked != null ||
                        rentalOrderRepository.countTotalByMonth(month) > rentalOrderRepository.countCompletedByMonth(month);
                item.put("status", unavailable ? "NOT_BILLABLE" : "UNSETTLED");
            }
            result.add(item);
        }
        return result;
    }

    @Transactional(rollbackFor = Exception.class, isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public void updateSettlement(Long groupId, String month, String status, String ignoredClientSnapshot) {
        if (!Arrays.asList("SETTLED", "UNSETTLED").contains(status)) throw new IllegalArgumentException("结算状态无效");
        // Calculation inputs are ledger-wide. Changing the selected local group cannot reopen a closed period.
        if (archives.hasSettledMonth(month)) throw new IllegalArgumentException("本月分账已关闭，结算状态不可更改");
        // Historical settled snapshots are immutable, including months without payroll.
        ProfitShareSettlement prior = settlementRepository.findByGroupAndMonth(groupId, month);
        if (prior != null && "SETTLED".equals(prior.getStatus())) {
            if ("SETTLED".equals(status)) { calculate(groupId, month); return; }
            throw new IllegalArgumentException("已结算记录保持原状态");
        }
        if (payrollAccounting != null && "SETTLED".equals(status)) payrollAccounting.lockAndRequirePaid(month);
        // Serialize proof linking with the proof month, including absent settlement rows.
        if (payrollAccounting != null && "SETTLED".equals(status)) payrollAccounting.lockCashFlowMonth(month);
        ProfitShareSettlement existing = settlementRepository.lockByGroupAndMonth(groupId, month);
        if (existing != null && "SETTLED".equals(existing.getStatus())) {
            if ("SETTLED".equals(status)) { calculate(groupId, month); return; }
            throw new IllegalArgumentException("已结算记录保持原状态");
        }
        String snapshot = null;
        if ("SETTLED".equals(status)) {
            java.time.YearMonth ym = java.time.YearMonth.parse(month);
            if (!ym.isBefore(java.time.YearMonth.from(payrollAccounting != null ? payrollAccounting.businessDate() : java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))))) throw new IllegalArgumentException("月份结束后再结算");
            if (rentalOrderRepository.countTotalByMonth(month) > rentalOrderRepository.countCompletedByMonth(month)) throw new IllegalArgumentException("本月订单尚未全部完成");
            Map<String,Object> result = calculate(groupId, month);
            if (result.containsKey("settledRecords") || archives.hasSettledMonth(month))
                throw new IllegalArgumentException("本月分账已关闭，结算状态不可更改");
            if (payrollAccounting != null) {
                Set<Long> members = getMembers(groupId).stream().map(ProfitShareMember::getUserId).collect(java.util.stream.Collectors.toSet());
                if (!members.containsAll(payrollAccounting.paidByUser(month).keySet())) throw new IllegalArgumentException("工资付款人未在分账组中，请先核对成员");
            }
            if (payrollAccounting != null) payrollAccounting.lockAndRequirePaid(month);
            try { snapshot = objectMapper.writeValueAsString(result); }
            catch (Exception ex) { throw new IllegalArgumentException("结算快照保存失败", ex); }
        }
        if (existing == null) { existing = new ProfitShareSettlement(); existing.setGroupId(groupId); existing.setMonth(month); }
        existing.setStatus(status); existing.setSettleTime(java.time.LocalDateTime.now(java.time.ZoneId.of("Asia/Shanghai")));
        if (snapshot != null) existing.setResultData(snapshot);
        if (existing.getId() == null) settlementRepository.insert(existing); else settlementRepository.updateById(existing);
    }

    private BigDecimal nvl(BigDecimal val) {
        return val != null ? val : BigDecimal.ZERO;
    }
}
