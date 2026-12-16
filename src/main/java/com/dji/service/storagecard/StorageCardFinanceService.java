package com.dji.service.storagecard;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.dji.common.dto.storagecard.*;
import com.dji.common.vo.storagecard.StorageCardFinanceVO;
import com.dji.common.vo.storagecard.StorageCardSummaryVO;
import com.dji.entity.*;
import com.dji.repository.*;
import com.dji.security.SecurityUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/** 存储卡管理员专用的成本、利润与售后核算。 */
@Service
@RequiredArgsConstructor
public class StorageCardFinanceService {
    private static final String READ_PERMISSION = "storage-card:finance";
    private static final String WRITE_PERMISSION = "storage-card:finance-update";
    private final StorageCardOrderRepository orderRepository;
    private final StorageCardOrderItemRepository itemRepository;
    private final StorageCardAfterSaleRepository afterSaleRepository;
    private final StorageCardFinanceAuditRepository auditRepository;
    private final PlatformMerchantRepository merchantRepository;
    private final StorageCardAccessPolicy accessPolicy;
    private final StorageCardAmountCalculator calculator;
    private final ObjectMapper objectMapper;

    public StorageCardFinanceVO finance(Long orderId) {
        requireAdmin(READ_PERMISSION);
        StorageCardOrder order = orderRepository.selectById(orderId);
        if (order == null) throw new IllegalArgumentException("订单不存在或无权查看");
        List<StorageCardOrderItem> items = itemRepository.findActiveByOrderId(orderId);
        List<StorageCardAfterSale> cases = afterSaleRepository.findActiveByOrderId(orderId);
        List<StorageCardFinanceAudit> audits = auditRepository.selectList(new LambdaQueryWrapper<StorageCardFinanceAudit>()
                .eq(StorageCardFinanceAudit::getOrderId, orderId).orderByDesc(StorageCardFinanceAudit::getCreatedAt).orderByDesc(StorageCardFinanceAudit::getId));
        return toFinanceVO(order, items, cases, audits);
    }

    @Transactional
    public StorageCardFinanceVO confirmFinance(Long orderId, StorageCardFinanceConfirmDTO dto) {
        requireAdmin(WRITE_PERMISSION);
        StorageCardOrder order = orderRepository.findActiveByIdForUpdate(orderId);
        if (order == null) throw new IllegalArgumentException("订单不存在或无权查看");
        if (dto.getVersion() == null || !dto.getVersion().equals(order.getVersion())) throw new IllegalArgumentException("订单已被更新，请刷新后重试");
        if (dto.getFinancialBasisVersion() == null || !dto.getFinancialBasisVersion().equals(order.getFinancialBasisVersion()))
            throw new IllegalArgumentException("订单核算依据已变化，请刷新后重试");
        List<StorageCardOrderItem> items = itemRepository.findActiveByOrderIdForUpdate(orderId);
        List<StorageCardAfterSale> cases = afterSaleRepository.findActiveByOrderIdForUpdate(orderId);
        String before = snapshot(order, items, cases);
        if (order.getPlatformFeeRate() == null) {
            if (!Boolean.TRUE.equals(dto.getConfirmCurrentFeeRate())) throw new IllegalArgumentException("费率快照缺失，请确认按当前店铺费率补齐");
            PlatformMerchant merchant = merchantRepository.selectById(order.getPlatformMerchantId());
            if (merchant == null || Boolean.TRUE.equals(merchant.getDeleteStatus()) || merchant.getFeeRate() == null)
                throw new IllegalArgumentException("当前店铺费率未配置，暂不能完成核算");
            order.setPlatformFeeRate(merchant.getFeeRate());
        }
        applyCosts(items, dto.getItemCosts());
        StorageCardAmounts amounts = calculator.calculate(order, items, cases);
        validateAfterSaleAmounts(order, items, cases, amounts);
        assignAmounts(order, amounts);
        if (!amounts.isComplete()) throw new IllegalArgumentException("成本或费率尚未补齐，暂不能确认利润");
        order.setAccountingStatus("CONFIRMED"); order.setConfirmedBasisVersion(order.getFinancialBasisVersion());
        order.setAccountedAt(LocalDateTime.now()); order.setAccountedBy(SecurityUtils.getCurrentUserId());
        order.setFinanceNote(dto.getReason().trim()); order.setVersion(order.getVersion() + 1);
        if (orderRepository.updateById(order) != 1) throw new IllegalArgumentException("订单已被更新，请刷新后重试");
        for (StorageCardOrderItem item : items) if (itemRepository.updateById(item) != 1) throw new IllegalStateException("成本核算保存失败");
        writeAudit(order, "确认核算", before, snapshot(order, items, cases), dto.getReason());
        return toFinanceVO(order, items, cases, auditRepository.selectList(new LambdaQueryWrapper<StorageCardFinanceAudit>()
                .eq(StorageCardFinanceAudit::getOrderId, orderId).orderByDesc(StorageCardFinanceAudit::getCreatedAt).orderByDesc(StorageCardFinanceAudit::getId)));
    }

    @Transactional
    public StorageCardFinanceVO verifyAfterSale(Long orderId, Long caseId, StorageCardAfterSaleVerifyDTO dto) {
        requireAdmin(WRITE_PERMISSION);
        StorageCardOrder order = orderRepository.findActiveByIdForUpdate(orderId);
        if (order == null) throw new IllegalArgumentException("订单不存在或无权查看");
        if (dto.getOrderVersion() == null || !dto.getOrderVersion().equals(order.getVersion())) throw new IllegalArgumentException("订单已被更新，请刷新后重试");
        List<StorageCardOrderItem> items = itemRepository.findActiveByOrderIdForUpdate(orderId);
        List<StorageCardAfterSale> cases = afterSaleRepository.findActiveByOrderIdForUpdate(orderId);
        StorageCardAfterSale target = cases.stream().filter(c -> caseId.equals(c.getId())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("售后记录不存在或无权查看"));
        boolean insuredReturnActive = cases.stream().anyMatch(c -> "INSURED_RETURN".equals(c.getIssueType())
                && "CONFIRMED".equals(c.getVerificationStatus()));
        if (insuredReturnActive && !"INSURED_RETURN".equals(target.getIssueType()))
            throw new IllegalArgumentException("整单退货已登记，其他售后核验暂不生效");
        if (dto.getVersion() == null || !dto.getVersion().equals(target.getVersion())) throw new IllegalArgumentException("售后记录已更新，请刷新后重试");
        String state = dto.getVerificationStatus();
        if (!Arrays.asList("CONFIRMED", "VOIDED").contains(state)) throw new IllegalArgumentException("售后核验状态无效");
        String before = snapshot(order, items, cases);
        if ("VOIDED".equals(state)) {
            target.setRefundAmount(zero()); target.setPlatformFeeRefundAmount(zero()); target.setReturnedGoodsCostAmount(zero()); target.setExtraCostAmount(zero());
        } else {
            target.setRefundAmount(nonNegative(dto.getRefundAmount(), "退款金额"));
            target.setPlatformFeeRefundAmount(nonNegative(dto.getPlatformFeeRefundAmount(), "手续费退回金额"));
            target.setReturnedGoodsCostAmount(nonNegative(dto.getReturnedGoodsCostAmount(), "退回商品成本"));
            target.setExtraCostAmount(nonNegative(dto.getExtraCostAmount(), "额外售后支出"));
        }
        target.setVerificationStatus(state); target.setVerificationNote(dto.getReason().trim());
        target.setVerifiedBy(SecurityUtils.getCurrentUserId()); target.setVerifiedAt(LocalDateTime.now()); target.setVersion(target.getVersion() + 1);
        if (afterSaleRepository.updateById(target) != 1) throw new IllegalArgumentException("售后记录已被更新，请刷新后重试");
        order.setFinancialBasisVersion((order.getFinancialBasisVersion() == null ? 0 : order.getFinancialBasisVersion()) + 1);
        order.setVersion(order.getVersion() + 1);
        List<StorageCardAfterSale> refreshed = afterSaleRepository.findActiveByOrderIdForUpdate(orderId);
        StorageCardAmounts amounts = calculator.calculate(order, items, refreshed);
        validateAfterSaleAmounts(order, items, refreshed, amounts);
        assignAmounts(order, amounts);
        if (amounts.isComplete()) {
            order.setAccountingStatus("CONFIRMED"); order.setConfirmedBasisVersion(order.getFinancialBasisVersion());
            order.setAccountedAt(LocalDateTime.now()); order.setAccountedBy(SecurityUtils.getCurrentUserId());
        } else {
            order.setAccountingStatus("REVIEW_REQUIRED");
        }
        order.setFinanceNote(dto.getReason().trim());
        if (orderRepository.updateById(order) != 1) throw new IllegalArgumentException("订单已被更新，请刷新后重试");
        writeAudit(order, "核验售后", before, snapshot(order, items, refreshed), dto.getReason());
        List<StorageCardFinanceAudit> audits = auditRepository.selectList(new LambdaQueryWrapper<StorageCardFinanceAudit>()
                .eq(StorageCardFinanceAudit::getOrderId, orderId).orderByDesc(StorageCardFinanceAudit::getCreatedAt).orderByDesc(StorageCardFinanceAudit::getId));
        return toFinanceVO(order, items, refreshed, audits);
    }

    public StorageCardSummaryVO summary(LocalDate startDate, LocalDate endDate, Long merchantId, Long creatorId, List<Long> pageOrderIds) {
        requireAdmin(READ_PERMISSION);
        LambdaQueryWrapper<StorageCardOrder> wrapper = new LambdaQueryWrapper<StorageCardOrder>()
                .eq(StorageCardOrder::getDeleteStatus, false);
        if (startDate != null) wrapper.ge(StorageCardOrder::getBusinessDate, startDate);
        if (endDate != null) wrapper.le(StorageCardOrder::getBusinessDate, endDate);
        if (merchantId != null) wrapper.eq(StorageCardOrder::getPlatformMerchantId, merchantId);
        if (creatorId != null) wrapper.eq(StorageCardOrder::getCreateUser, creatorId);
        List<StorageCardOrder> orders = orderRepository.selectList(wrapper);
        StorageCardSummaryVO vo = new StorageCardSummaryVO();
        Map<Long, StorageCardSummaryVO.Group> shops = new LinkedHashMap<>(), creators = new LinkedHashMap<>();
        for (StorageCardOrder order : orders) {
            vo.setSalesAmount(vo.getSalesAmount().add(value(order.getSalesAmount())));
            boolean confirmed = "CONFIRMED".equals(order.getAccountingStatus())
                    && Objects.equals(order.getFinancialBasisVersion(), order.getConfirmedBasisVersion());
            if (confirmed) {
                vo.setConfirmedRefundAmount(vo.getConfirmedRefundAmount().add(value(order.getRefundAmount())));
                vo.setConfirmedProfitAmount(vo.getConfirmedProfitAmount().add(value(order.getProfitAmount())));
            } else if ("REVIEW_REQUIRED".equals(order.getAccountingStatus())) {
                vo.setReviewRequiredCount(vo.getReviewRequiredCount() + 1);
                vo.setReviewRequiredSalesAmount(vo.getReviewRequiredSalesAmount().add(value(order.getSalesAmount())));
            } else {
                vo.setPendingCount(vo.getPendingCount() + 1);
                vo.setPendingSalesAmount(vo.getPendingSalesAmount().add(value(order.getSalesAmount())));
            }
            addGroup(shops, order.getPlatformMerchantId(), order.getPlatformMerchantName(), order, confirmed);
            addGroup(creators, order.getCreateUser(), order.getCreatorNameSnapshot(), order, confirmed);
        }
        vo.setByShop(new ArrayList<>(shops.values())); vo.setByCreator(new ArrayList<>(creators.values()));
        if (pageOrderIds != null && !pageOrderIds.isEmpty()) {
            Set<Long> requested = new HashSet<>(pageOrderIds);
            for (StorageCardOrder order : orders) if (requested.contains(order.getId())) {
                StorageCardSummaryVO.OrderFinanceSummary row = new StorageCardSummaryVO.OrderFinanceSummary();
                row.setOrderId(String.valueOf(order.getId())); row.setAccountingStatus(order.getAccountingStatus());
                row.setGoodsCostAmount(order.getGoodsCostAmount()); row.setPlatformFeeAmount(order.getPlatformFeeAmount());
                row.setProfitAmount(order.getProfitAmount()); row.setFinancialBasisVersion(order.getFinancialBasisVersion());
                row.setConfirmedBasisVersion(order.getConfirmedBasisVersion()); vo.getPageFinance().add(row);
            }
        }
        return vo;
    }

    private void requireAdmin(String permission) {
        if (!accessPolicy.canManageFinance(permission)) throw new IllegalArgumentException("仅管理员可查看或修改成本与利润");
    }

    private void applyCosts(List<StorageCardOrderItem> items, List<StorageCardItemCostDTO> costs) {
        if (costs == null || costs.size() != items.size()) throw new IllegalArgumentException("需要为每条有效商品明细填写成本");
        Map<Long, StorageCardItemCostDTO> map = new HashMap<>();
        for (StorageCardItemCostDTO cost : costs) {
            if (cost.getItemId() == null || map.put(cost.getItemId(), cost) != null) throw new IllegalArgumentException("商品成本清单存在重复或缺失明细");
            if (cost.getUnitCost() == null || cost.getUnitCost().compareTo(BigDecimal.ZERO) < 0) throw new IllegalArgumentException("单位成本不能为负数");
            if (cost.getUnitCost().compareTo(BigDecimal.ZERO) == 0 && !StringUtils.hasText(cost.getCostNote())) throw new IllegalArgumentException("零成本需要填写说明");
        }
        for (StorageCardOrderItem item : items) {
            StorageCardItemCostDTO cost = map.remove(item.getId());
            if (cost == null) throw new IllegalArgumentException("商品成本清单与订单明细不一致");
            item.setUnitCost(scale(cost.getUnitCost()));
            item.setCostAmount(item.getUnitCost().multiply(BigDecimal.valueOf(item.getQuantity())).setScale(3, RoundingMode.HALF_UP));
            item.setCostNote(trimToNull(cost.getCostNote()));
        }
        if (!map.isEmpty()) throw new IllegalArgumentException("商品成本清单包含其他订单明细");
    }

    private void validateAfterSaleAmounts(StorageCardOrder order, List<StorageCardOrderItem> items,
                                          List<StorageCardAfterSale> cases, StorageCardAmounts amounts) {
        if (amounts.getRefundAmount().compareTo(value(order.getSalesAmount())) > 0) throw new IllegalArgumentException("累计退款不能超过商品销售实收");
        if (amounts.getPlatformFeeAmount() != null && amounts.getPlatformFeeRefundAmount().compareTo(amounts.getPlatformFeeAmount()) > 0)
            throw new IllegalArgumentException("累计手续费退回不能超过平台手续费");
        BigDecimal totalCost = items.stream().map(i -> i.getUnitCost() == null ? zero() : i.getUnitCost().multiply(BigDecimal.valueOf(i.getQuantity())).setScale(3, RoundingMode.HALF_UP))
                .reduce(zero(), BigDecimal::add);
        if (amounts.getReturnedGoodsCostAmount().compareTo(totalCost) > 0) throw new IllegalArgumentException("累计退回商品成本不能超过已确认商品成本");
        Map<Long, BigDecimal> itemLimits = items.stream().filter(i -> i.getId() != null && i.getUnitCost() != null)
                .collect(Collectors.toMap(StorageCardOrderItem::getId, i -> i.getUnitCost().multiply(BigDecimal.valueOf(i.getQuantity())).setScale(3, RoundingMode.HALF_UP)));
        Map<Long, BigDecimal> returnedByItem = new HashMap<>();
        for (StorageCardAfterSale a : cases) if ("CONFIRMED".equals(a.getVerificationStatus()) && a.getItemId() != null)
            returnedByItem.merge(a.getItemId(), value(a.getReturnedGoodsCostAmount()), BigDecimal::add);
        for (Map.Entry<Long, BigDecimal> e : returnedByItem.entrySet()) {
            if (!itemLimits.containsKey(e.getKey()) || e.getValue().compareTo(itemLimits.get(e.getKey())) > 0)
                throw new IllegalArgumentException("单条商品退回成本不能超过该商品已确认成本");
        }
    }

    private void assignAmounts(StorageCardOrder order, StorageCardAmounts amounts) {
        order.setSalesAmount(amounts.getSalesAmount()); order.setPlatformFeeAmount(amounts.getPlatformFeeAmount());
        order.setGoodsCostAmount(amounts.getGoodsCostAmount()); order.setRefundAmount(amounts.getRefundAmount());
        order.setPlatformFeeRefundAmount(amounts.getPlatformFeeRefundAmount()); order.setReturnedGoodsCostAmount(amounts.getReturnedGoodsCostAmount());
        order.setAfterSaleCostAmount(amounts.getAfterSaleCostAmount());
        if (amounts.isComplete()) order.setProfitAmount(amounts.getProfitAmount());
    }

    private StorageCardFinanceVO toFinanceVO(StorageCardOrder order, List<StorageCardOrderItem> items,
                                              List<StorageCardAfterSale> cases, List<StorageCardFinanceAudit> audits) {
        StorageCardFinanceVO vo = new StorageCardFinanceVO();
        vo.setOrderId(String.valueOf(order.getId())); vo.setVersion(order.getVersion()); vo.setFinancialBasisVersion(order.getFinancialBasisVersion());
        vo.setConfirmedBasisVersion(order.getConfirmedBasisVersion()); vo.setAccountingStatus(order.getAccountingStatus());
        vo.setSalesAmount(order.getSalesAmount()); vo.setPlatformFeeRate(order.getPlatformFeeRate()); vo.setPlatformFeeAmount(order.getPlatformFeeAmount());
        vo.setGoodsCostAmount(order.getGoodsCostAmount()); vo.setRefundAmount(order.getRefundAmount()); vo.setPlatformFeeRefundAmount(order.getPlatformFeeRefundAmount());
        vo.setReturnedGoodsCostAmount(order.getReturnedGoodsCostAmount()); vo.setAfterSaleCostAmount(order.getAfterSaleCostAmount());
        vo.setShippingCost(order.getShippingCost()); vo.setProfitAmount(order.getProfitAmount()); vo.setAccountedAt(order.getAccountedAt());
        vo.setAccountedBy(order.getAccountedBy() == null ? null : String.valueOf(order.getAccountedBy())); vo.setFinanceNote(order.getFinanceNote());
        for (StorageCardOrderItem item : items) {
            StorageCardFinanceVO.ItemCost row = new StorageCardFinanceVO.ItemCost(); row.setItemId(item.getId() == null ? null : String.valueOf(item.getId())); row.setProductName(item.getProductName());
            row.setSpecification(item.getSpecification()); row.setQuantity(item.getQuantity()); row.setUnitCost(item.getUnitCost());
            row.setCostAmount(item.getCostAmount()); row.setCostNote(item.getCostNote()); vo.getItemCosts().add(row);
        }
        for (StorageCardAfterSale item : cases) {
            StorageCardFinanceVO.AfterSaleAmount row = new StorageCardFinanceVO.AfterSaleAmount(); row.setId(item.getId() == null ? null : String.valueOf(item.getId())); row.setIssueType(item.getIssueType());
            row.setVerificationStatus(item.getVerificationStatus()); row.setRefundAmount(item.getRefundAmount()); row.setPlatformFeeRefundAmount(item.getPlatformFeeRefundAmount());
            row.setReturnedGoodsCostAmount(item.getReturnedGoodsCostAmount()); row.setExtraCostAmount(item.getExtraCostAmount());
            row.setVerificationNote(item.getVerificationNote()); row.setVersion(item.getVersion()); vo.getAfterSales().add(row);
        }
        for (StorageCardFinanceAudit audit : audits) {
            StorageCardFinanceVO.AuditEntry row = new StorageCardFinanceVO.AuditEntry(); row.setId(audit.getId() == null ? null : String.valueOf(audit.getId())); row.setAction(audit.getAction());
            row.setBeforeSnapshot(audit.getBeforeSnapshot()); row.setAfterSnapshot(audit.getAfterSnapshot()); row.setReason(audit.getReason());
            row.setOperatorName(audit.getOperatorNameSnapshot()); row.setCreatedAt(audit.getCreatedAt()); vo.getAuditHistory().add(row);
        }
        return vo;
    }

    private void writeAudit(StorageCardOrder order, String action, String before, String after, String reason) {
        StorageCardFinanceAudit audit = new StorageCardFinanceAudit(); audit.setId(IdWorker.getId()); audit.setOrderId(order.getId());
        audit.setAction(action); audit.setBeforeSnapshot(before); audit.setAfterSnapshot(after); audit.setReason(reason.trim());
        audit.setOperatorId(SecurityUtils.getCurrentUserId()); audit.setOperatorNameSnapshot(StorageCardAccessPolicy.currentOperatorName());
        audit.setCreatedAt(LocalDateTime.now()); auditRepository.insert(audit);
    }

    private String snapshot(StorageCardOrder order, List<StorageCardOrderItem> items, List<StorageCardAfterSale> cases) {
        Map<String, Object> root = new LinkedHashMap<>(); root.put("accountingStatus", order.getAccountingStatus()); root.put("financialBasisVersion", order.getFinancialBasisVersion());
        root.put("salesAmount", order.getSalesAmount()); root.put("platformFeeRate", order.getPlatformFeeRate()); root.put("platformFeeAmount", order.getPlatformFeeAmount());
        root.put("goodsCostAmount", order.getGoodsCostAmount()); root.put("refundAmount", order.getRefundAmount()); root.put("platformFeeRefundAmount", order.getPlatformFeeRefundAmount());
        root.put("returnedGoodsCostAmount", order.getReturnedGoodsCostAmount()); root.put("afterSaleCostAmount", order.getAfterSaleCostAmount()); root.put("profitAmount", order.getProfitAmount());
        root.put("items", items.stream().map(i -> {
            Map<String,Object> row = new LinkedHashMap<>(); row.put("itemId", i.getId()); row.put("quantity", i.getQuantity());
            row.put("unitCost", i.getUnitCost()); row.put("costAmount", i.getCostAmount()); row.put("costNote", i.getCostNote()); return row;
        }).collect(Collectors.toList()));
        root.put("afterSales", cases.stream().map(a -> {
            Map<String,Object> row = new LinkedHashMap<>(); row.put("id", a.getId()); row.put("verificationStatus", a.getVerificationStatus());
            row.put("refundAmount", a.getRefundAmount()); row.put("platformFeeRefundAmount", a.getPlatformFeeRefundAmount());
            row.put("returnedGoodsCostAmount", a.getReturnedGoodsCostAmount()); row.put("extraCostAmount", a.getExtraCostAmount()); return row;
        }).collect(Collectors.toList()));
        try { return objectMapper.writeValueAsString(root); } catch (Exception e) { throw new IllegalStateException("核算快照无法保存"); }
    }

    private void addGroup(Map<Long, StorageCardSummaryVO.Group> groups, Long id, String name, StorageCardOrder order, boolean confirmed) {
        StorageCardSummaryVO.Group group = groups.computeIfAbsent(id, key -> { StorageCardSummaryVO.Group g = new StorageCardSummaryVO.Group(); g.setId(key == null ? null : String.valueOf(key)); g.setName(name); return g; });
        group.setOrderCount(group.getOrderCount() + 1); group.setSalesAmount(group.getSalesAmount().add(value(order.getSalesAmount())));
        if (confirmed) group.setProfitAmount(group.getProfitAmount().add(value(order.getProfitAmount())));
    }
    private static BigDecimal nonNegative(BigDecimal v, String label) { if (v == null || v.compareTo(BigDecimal.ZERO) < 0) throw new IllegalArgumentException(label + "不能为空且不能为负数"); return scale(v); }
    private static BigDecimal value(BigDecimal v) { return v == null ? zero() : v; }
    private static BigDecimal scale(BigDecimal v) { return v.setScale(3, RoundingMode.HALF_UP); }
    private static BigDecimal zero() { return BigDecimal.ZERO.setScale(3, RoundingMode.HALF_UP); }
    private static String trimToNull(String s) { return StringUtils.hasText(s) ? s.trim() : null; }
}
