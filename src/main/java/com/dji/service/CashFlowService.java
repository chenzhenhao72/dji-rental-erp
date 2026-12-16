package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.dji.common.dto.CashFlowDTO;
import com.dji.common.vo.CashFlowVo;
import com.dji.common.PageDTO;
import com.dji.common.PageVO;
import com.dji.entity.CashFlow;
import com.dji.repository.CashFlowRepository;
import com.dji.security.DataScope;
import com.dji.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 资金流动服务 — 管理租赁以外的入账/出账流水。
 */
@Service
@RequiredArgsConstructor
public class CashFlowService {
    @org.springframework.beans.factory.annotation.Autowired
    private PayrollAccountingService payrollAccounting;

    private final CashFlowRepository cashFlowRepository;

    /** 分页查询 */
    public PageVO<CashFlowVo> page(PageDTO dto) {
        Page<CashFlowVo> page = new Page<>(dto.getCurrent(), dto.getSize());
        if (!DataScope.canViewAllOrders()) {
            Long userId = SecurityUtils.getCurrentUserId();
            dto.setCreateUser(userId != null ? userId : -1L);
        } else {
            dto.setCreateUser(null);
        }
        List<CashFlowVo> vo = cashFlowRepository.findPage(page, dto);
        page.setRecords(vo);
        return PageVO.of(page);
    }

    /** 按 ID 查询 */
    public CashFlow getById(Long id) {
        return requireAccessible(id);
    }

    /** 新增（DTO 版本） */
    @Transactional
    public void add(CashFlowDTO dto) {
        CashFlow entity = new CashFlow();
        entity.setType(dto.getType());
        entity.setAmount(dto.getAmount());
        entity.setOccurTime(dto.getOccurTime());
        entity.setDescription(dto.getDescription());
        entity.setPayMethod(dto.getPayMethod());
        entity.setBillNo(dto.getBillNo());
        entity.setBankInfo(dto.getBankInfo());
        add(entity);
    }

    /** 更新（DTO 版本） */
    @Transactional
    public void update(CashFlowDTO dto) {
        LegacyHistoryMutationGuard.assertCashFlowMutable(requireAccessible(dto.getId()));
        CashFlow entity = new CashFlow();
        entity.setId(dto.getId());
        entity.setType(dto.getType());
        entity.setAmount(dto.getAmount());
        entity.setOccurTime(dto.getOccurTime());
        entity.setDescription(dto.getDescription());
        entity.setPayMethod(dto.getPayMethod());
        entity.setBillNo(dto.getBillNo());
        entity.setBankInfo(dto.getBankInfo());
        // 仅全量权限可改归属人
        if (dto.getCreateUser() != null && DataScope.canViewAllOrders()) {
            entity.setCreateUser(dto.getCreateUser());
        }
        update(entity);
    }

    /** 新增 */
    @Transactional
    public void add(CashFlow entity) {
        LegacyHistoryMutationGuard.assertCashFlowMutable(entity);
        if (entity.getOccurTime() == null) {
            entity.setOccurTime(LocalDateTime.now());
        }
        cashFlowRepository.insert(entity);
    }

    /** 更新 */
    @Transactional
    public void update(CashFlow entity) {
        LegacyHistoryMutationGuard.assertCashFlowMutable(requireAccessible(entity.getId()));
        if (payrollAccounting != null) payrollAccounting.assertCashFlowMutable(entity.getId());
        cashFlowRepository.updateById(entity);
    }

    /** 软删除 */
    @Transactional
    public void delete(Long id) {
        LegacyHistoryMutationGuard.assertCashFlowMutable(requireAccessible(id));
        if (payrollAccounting != null) payrollAccounting.assertCashFlowMutable(id);
        cashFlowRepository.deleteById(id);
    }

    /** Existing reporting callers expect recognized amounts, not the raw cash ledger. */
    public Map<String, Object> summary() {
        PageDTO filter = new PageDTO();
        filter.setReportOnly(true);
        return summary(filter);
    }

    /** Report drilldown filters match the ledger page; pagination never truncates the totals. */
    public Map<String, Object> summary(PageDTO filter) {
        LambdaQueryWrapper<CashFlow> w = ReportingLedgerScope.cash(filter.getStartDate(), filter.getEndDate());
        if ("LEGACY".equals(filter.getHistorySource())) w.isNotNull(CashFlow::getHistorySourceSite);
        if ("LOCAL".equals(filter.getHistorySource())) w.isNull(CashFlow::getHistorySourceSite);
        if (filter.getType() != null) w.eq(CashFlow::getType, filter.getType());
        if (filter.getKeyword() != null && !filter.getKeyword().isEmpty()) {
            w.like(CashFlow::getDescription, filter.getKeyword());
        }
        List<CashFlow> all = filter.isReportOnly()
                ? ReportingLedgerScope.recognizedCash(cashFlowRepository, payrollAccounting, w)
                : cashFlowRepository.selectList(w);

        BigDecimal income  = all.stream().filter(c -> c.getType() != null && c.getType() == 1)
                .map(c -> c.getAmount() != null ? c.getAmount() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(3, RoundingMode.HALF_UP);
        BigDecimal expense = all.stream().filter(c -> c.getType() != null && c.getType() == 2)
                .map(c -> c.getAmount() != null ? c.getAmount() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(3, RoundingMode.HALF_UP);
        BigDecimal net = income.subtract(expense).setScale(3, RoundingMode.HALF_UP);

        Map<String, Object> result = new java.util.HashMap<>();
        result.put("totalIncome", income);
        result.put("totalExpense", expense);
        result.put("net", net);
        return result;
    }

    private CashFlow requireAccessible(Long id) {
        LambdaQueryWrapper<CashFlow> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(CashFlow::getId, id).eq(CashFlow::getDeleteStatus, false);
        CashFlow exist = cashFlowRepository.selectOne(wrapper);
        if (exist == null) {
            throw new IllegalArgumentException("记录不存在");
        }
        if (!DataScope.canViewAllOrders()) {
            Long userId = SecurityUtils.getCurrentUserId();
            if (userId == null || !Objects.equals(userId, exist.getCreateUser())) {
                throw new IllegalArgumentException("无权限访问该流水");
            }
        }
        return exist;
    }
}
