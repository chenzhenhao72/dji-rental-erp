package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.dji.common.EquipmentStatusRules;
import com.dji.common.PageDTO;
import com.dji.common.PageVO;
import com.dji.common.vo.EquipmentSaleVO;
import com.dji.entity.Category;
import com.dji.entity.User;
import com.dji.repository.UserRepository;
import com.dji.entity.Equipment;
import com.dji.entity.EquipmentDirectShipPlan;
import com.dji.entity.EquipmentSale;
import com.dji.entity.RentalOrder;
import com.dji.repository.CategoryRepository;
import com.dji.repository.EquipmentDirectShipPlanRepository;
import com.dji.repository.EquipmentRepository;
import com.dji.repository.EquipmentSaleRepository;
import com.dji.repository.RentalOrderRepository;
import com.dji.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class EquipmentSaleService {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final String UNSETTLED = "UNSETTLED";
    private static final String SETTLED = "SETTLED";

    private final EquipmentRepository equipmentRepository;
    private final RentalOrderRepository orderRepository;
    private final EquipmentDirectShipPlanRepository directShipPlanRepository;
    private final EquipmentSaleRepository saleRepository;
    private final CategoryRepository categoryRepository;
    private final AuditLogService auditLogService;
    private final UserRepository userRepository;

    @Transactional
    public void sell(Long equipmentId, BigDecimal salePrice) {
        if (equipmentId == null) throw new IllegalArgumentException("设备 ID 不能为空");
        if (salePrice == null || salePrice.signum() <= 0) throw new IllegalArgumentException("卖出金额必须大于 0");
        Equipment equipment = equipmentRepository.findByIdForUpdate(equipmentId);
        if (equipment == null) throw new IllegalArgumentException("设备不存在");
        if (EquipmentStatusRules.isSold(equipment.getStatus())) throw new IllegalArgumentException("该设备已卖出");
        if (equipment.getPrice() == null || equipment.getPrice().signum() <= 0) throw new IllegalArgumentException("请先在设备档案补充购买价格");

        LambdaQueryWrapper<EquipmentSale> existing = new LambdaQueryWrapper<>();
        existing.eq(EquipmentSale::getEquipmentId, equipmentId).eq(EquipmentSale::getDeleteStatus, false);
        if (saleRepository.selectCount(existing) > 0) throw new IllegalArgumentException("该设备已有卖出记录");

        LocalDateTime now = LocalDateTime.now(ZONE);
        EquipmentSale sale = new EquipmentSale();
        sale.setEquipmentId(equipmentId);
        sale.setPurchasePriceSnapshot(equipment.getPrice());
        sale.setSalePrice(salePrice);
        sale.setSoldAt(now);
        sale.setSoldBy(SecurityUtils.getCurrentUserId());
        sale.setSettlementStatus(UNSETTLED);
        sale.setDeleteStatus(false);
        saleRepository.insert(sale);

        equipment.setStatus(EquipmentStatusRules.SOLD);
        equipmentRepository.updateById(equipment);
        auditLogService.record("设备档案", "卖出设备", equipment.getName() + " / " + equipment.getSn(),
                "purchasePrice=" + equipment.getPrice() + ", salePrice=" + salePrice
                        + ", soldAt=" + now + ", soldBy=" + sale.getSoldBy());
    }

    @Transactional
    public void settle(Long saleId, LocalDate settlementDate, String settlementNote) {
        if (saleId == null) throw new IllegalArgumentException("卖出记录 ID 不能为空");
        if (settlementDate == null) throw new IllegalArgumentException("请选择结算日期");
        if (settlementDate.isAfter(LocalDate.now(ZONE))) throw new IllegalArgumentException("结算日期不能晚于今天");
        String note = settlementNote == null ? "" : settlementNote.trim();
        if (note.isEmpty()) throw new IllegalArgumentException("请填写结算备注或凭证");
        EquipmentSale sale = saleRepository.findByIdForUpdate(saleId);
        if (sale == null) throw new IllegalArgumentException("卖出记录不存在");
        if (SETTLED.equals(sale.getSettlementStatus())) {
            if (Objects.equals(settlementDate, sale.getSettlementDate()) && Objects.equals(note, sale.getSettlementNote())) return;
            throw new IllegalArgumentException("该记录已结算，结算信息不能覆盖");
        }
        sale.setSettlementStatus(SETTLED);
        sale.setSettlementDate(settlementDate);
        sale.setSettlementNote(note);
        sale.setSettledAt(LocalDateTime.now(ZONE));
        sale.setSettledBy(SecurityUtils.getCurrentUserId());
        saleRepository.updateById(sale);
        auditLogService.record("设备档案", "结算卖出款", "设备卖出记录 " + saleId,
                "settlementDate=" + settlementDate + ", settlementNote=" + note
                        + ", settledAt=" + sale.getSettledAt() + ", settledBy=" + sale.getSettledBy());
    }

    public PageVO<EquipmentSaleVO> page(PageDTO dto) {
        long current = dto.getCurrent() == null || dto.getCurrent() < 1 ? 1 : dto.getCurrent();
        long size = dto.getSize() == null || dto.getSize() < 1 ? 10 : Math.min(dto.getSize(), 100);
        Page<EquipmentSale> page = new Page<>(current, size);
        LambdaQueryWrapper<EquipmentSale> wrapper = new LambdaQueryWrapper<EquipmentSale>()
                .eq(EquipmentSale::getDeleteStatus, false);
        String keyword = dto.getKeyword() == null ? "" : dto.getKeyword().trim();
        if (!keyword.isEmpty()) {
            List<Equipment> matched = equipmentRepository.selectList(new LambdaQueryWrapper<Equipment>()
                    .eq(Equipment::getDeleteStatus, false)
                    .and(w -> w.like(Equipment::getName, keyword).or().like(Equipment::getSn, keyword)));
            List<Long> ids = matched.stream().map(Equipment::getId).collect(Collectors.toList());
            if (ids.isEmpty()) return PageVO.of(Collections.emptyList(), 0L, current, size);
            wrapper.in(EquipmentSale::getEquipmentId, ids);
        }
        wrapper.orderByDesc(EquipmentSale::getSoldAt).orderByDesc(EquipmentSale::getId);
        Page<EquipmentSale> result = saleRepository.selectPage(page, wrapper);
        List<Long> equipmentIds = result.getRecords().stream().map(EquipmentSale::getEquipmentId).distinct().collect(Collectors.toList());
        Map<Long, Equipment> equipmentMap = equipmentIds.isEmpty() ? Collections.emptyMap()
                : equipmentRepository.selectBatchIds(equipmentIds).stream()
                .collect(Collectors.toMap(Equipment::getId, e -> e, (a, b) -> a));
        Map<Long, String> categoryMap = categoryRepository.selectList(null).stream()
                .collect(Collectors.toMap(Category::getId, Category::getName, (a, b) -> a));
        List<Long> sellerIds = result.getRecords().stream().map(EquipmentSale::getSoldBy)
                .filter(Objects::nonNull).distinct().collect(Collectors.toList());
        Map<Long, String> sellerNames = sellerIds.isEmpty() ? Collections.emptyMap()
                : userRepository.selectList(new LambdaQueryWrapper<User>()
                    .select(User::getId, User::getName, User::getUsername).in(User::getId, sellerIds)).stream()
                .collect(Collectors.toMap(User::getId, u ->
                    u.getName() != null && !u.getName().trim().isEmpty() ? u.getName()
                        : (u.getUsername() == null ? "用户 #" + u.getId() : u.getUsername()), (a, b) -> a));
        List<EquipmentSaleVO> records = new ArrayList<>();
        for (EquipmentSale sale : result.getRecords()) {
            Equipment equipment = equipmentMap.get(sale.getEquipmentId());
            EquipmentSaleVO vo = new EquipmentSaleVO();
            vo.setId(sale.getId());
            vo.setEquipmentId(sale.getEquipmentId());
            vo.setSn(equipment == null ? null : equipment.getSn());
            vo.setEquipmentName(equipment == null ? "设备档案已移除" : equipment.getName());
            vo.setCategoryName(equipment == null ? null : categoryMap.get(equipment.getCategoryId()));
            if (SecurityUtils.hasPermission("equipment:sell")) {
                vo.setPurchasePrice(sale.getPurchasePriceSnapshot());
                vo.setSalePrice(sale.getSalePrice());
            }
            vo.setSoldAt(sale.getSoldAt());
            boolean mirror = Boolean.TRUE.equals(sale.getSyncReadOnly());
            vo.setSyncReadOnly(mirror);
            vo.setSyncSource(sale.getSyncSource());
            vo.setSoldBy(mirror ? null : sale.getSoldBy());
            vo.setSoldByName(mirror ? (sale.getSyncSoldByName() == null ? "未记录" : sale.getSyncSoldByName()) : sale.getSoldBy() == null ? "未记录"
                    : sellerNames.getOrDefault(sale.getSoldBy(), "用户 #" + sale.getSoldBy()));
            if (SecurityUtils.hasPermission("equipment:settle")) {
                vo.setSettlementStatus(sale.getSettlementStatus());
                vo.setSettlementDate(sale.getSettlementDate());
                vo.setSettlementNote(sale.getSettlementNote());
            }
            records.add(vo);
        }
        return PageVO.of(records, result.getTotal(), result.getCurrent(), result.getSize());
    }
}
