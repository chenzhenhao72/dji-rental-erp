package com.dji.service;

import cn.hutool.core.lang.Assert;
import com.dji.common.EquipmentStatusRules;
import com.dji.common.OrderStatusRules;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.dji.common.PageDTO;
import com.dji.common.PageVO;
import com.dji.common.dto.EquipmentDTO;
import com.dji.entity.Category;
import com.dji.entity.Equipment;
import com.dji.entity.RentalOrder;
import com.dji.entity.User;
import com.dji.repository.CategoryRepository;
import com.dji.repository.EquipmentRepository;
import com.dji.repository.RentalOrderRepository;
import com.dji.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import cn.hutool.core.bean.BeanUtil;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 设备档案服务
 * <p>管理 eq_equipment 表，包括分页查询（支持按日期范围过滤可用设备）、
 * 增删改、状态切换（AVAILABLE→RENTED→MAINTENANCE→BROKEN→DISABLED），
 * 自动关联分类名称填充。</p>
 */
@Service
@RequiredArgsConstructor
public class EquipmentService {

    private final EquipmentRepository equipmentRepository;
    private final CategoryRepository categoryRepository;
    private final RentalOrderRepository orderRepository;
    private final UserRepository userRepository;

    /**
     * 分页查询设备。
     * <p>若传入 startDate/endDate，只返回该时间段内没有订单冲突的设备。</p>
     */
    public PageVO<Equipment> page(PageDTO dto) {
        Page<Equipment> page = new Page<>(dto.getCurrent(), dto.getSize());
        LambdaQueryWrapper<Equipment> wrapper = buildPageWrapper(dto);
        if (EquipmentStatusRules.AVAILABLE.equals(dto.getStatus()) || EquipmentStatusRules.RENTED.equals(dto.getStatus())) {
            // Filter on the same derived state that the list displays, not an hourly cached status.
            List<Equipment> candidates = equipmentRepository.selectList(wrapper);
            EquipmentRentalStatusPolicy.attach(candidates, orderRepository);
            List<Equipment> matches = candidates.stream().filter(e -> dto.getStatus().equals(e.getStatus()))
                    .filter(e -> dto.getStartDate() == null || dto.getEndDate() == null
                            || isAvailableInRangeWithShipping(e.getId(), dto.getStartDate(), dto.getEndDate()))
                    .collect(Collectors.toList());
            long current = dto.getCurrent() == null ? 1L : Math.max(1L, dto.getCurrent());
            long size = dto.getSize() == null ? 10L : Math.max(1L, dto.getSize());
            int from = (int)Math.min(matches.size(), (current - 1L) * size);
            int to = (int)Math.min(matches.size(), from + size);
            List<Equipment> records = matches.subList(from, to);
            fillCategoryNames(records);
            return PageVO.of(records, (long)matches.size(), current, size);
        }
        Page<Equipment> result = equipmentRepository.selectPage(page, wrapper);

        List<Equipment> filteredRecords = result.getRecords();
        if (dto.getStartDate() != null && dto.getEndDate() != null) {
            filteredRecords = result.getRecords().stream()
                    .filter(e -> isAvailableInRangeWithShipping(e.getId(), dto.getStartDate(), dto.getEndDate()))
                    .collect(Collectors.toList());
        }

        EquipmentRentalStatusPolicy.attach(filteredRecords, orderRepository);
        fillCategoryNames(filteredRecords);
        return PageVO.of(filteredRecords, result.getTotal(), result.getCurrent(), result.getSize());
    }

    /** 查询所有未删除设备，带分类名称 */
    public List<Equipment> list() {
        LambdaQueryWrapper<Equipment> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Equipment::getDeleteStatus, false).ne(Equipment::getStatus, EquipmentStatusRules.SOLD);
        List<Equipment> result = equipmentRepository.selectList(wrapper);
        EquipmentRentalStatusPolicy.attach(result, orderRepository);
        fillCategoryNames(result);
        return result;
    }

    /** 按 ID 查询单个设备 */
    public Equipment getById(Long id) {
        Equipment equipment = equipmentRepository.findById(id);
        if (equipment != null) {
            EquipmentRentalStatusPolicy.attach(Collections.singletonList(equipment), orderRepository);
            Category category = categoryRepository.selectById(equipment.getCategoryId());
            if (category != null) {
                equipment.setCategoryName(category.getName());
            }
        }
        return equipment;
    }

    /**
     * 新增设备（DTO 版本）。
     */
    @Transactional
    public void add(EquipmentDTO dto) {
        Equipment equipment = toEntity(dto);
        add(equipment);
    }

    /**
     * 更新设备（DTO 版本）。
     */
    @Transactional
    public void update(EquipmentDTO dto) {
        Assert.notNull(dto.getId(), "设备 ID 不能为空");
        Equipment equipment = toEntity(dto);
        equipment.setId(dto.getId());
        update(equipment);
    }

    private Equipment toEntity(EquipmentDTO dto) {
        Equipment equipment = new Equipment();
        BeanUtil.copyProperties(dto, equipment);
        return equipment;
    }

    /** 新增设备，SN 不可重复 */
    @Transactional
    public void add(Equipment equipment) {
        Equipment exist = equipmentRepository.findBySn(equipment.getSn());
        if (exist != null) {
            throw new IllegalArgumentException("设备序列号已存在");
        }
        equipment.setStatus(equipment.getStatus() == null
                ? EquipmentStatusRules.AVAILABLE : EquipmentStatusRules.requireKnown(equipment.getStatus()));
        rejectSoldWrite(equipment.getStatus());
        if (EquipmentStatusRules.RENTED.equals(equipment.getStatus())) throw new IllegalArgumentException("新增设备默认可租，已租状态由系统识别");
        normalizeHolder(equipment);
        normalizePurchaserForAdd(equipment);
        equipmentRepository.insert(equipment);
    }

    /**
     * 更新设备，SN 不可与其他设备冲突（排除自身）。
     */
    @Transactional
    public void update(Equipment equipment) {
        // 与卖出流程共享设备行锁，避免旧编辑请求在卖出提交后覆盖 SOLD 状态。
        Equipment exist = equipmentRepository.findByIdForUpdate(equipment.getId());
        if (exist == null) {
            throw new IllegalArgumentException("设备不存在");
        }
        // 检查 SN 是否被其他设备占用
        LambdaQueryWrapper<Equipment> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Equipment::getSn, equipment.getSn())
                .ne(Equipment::getId, equipment.getId())
                .eq(Equipment::getDeleteStatus, false);
        if (equipmentRepository.selectCount(wrapper) > 0) {
            throw new IllegalArgumentException("设备序列号已存在");
        }
        equipment.setStatus(EquipmentRentalStatusPolicy.requireWritable(equipment.getStatus(), exist.getStatus(),
                EquipmentRentalStatusPolicy.current(orderRepository, equipment.getId())));
        if (EquipmentStatusRules.isSold(exist.getStatus())) {
            throw new IllegalArgumentException("已卖出设备档案不可编辑");
        }
        rejectSoldWrite(equipment.getStatus());
        normalizeHolder(equipment);
        normalizePurchaserForUpdate(equipment, exist);
        equipmentRepository.updateById(equipment);
        syncHolderFields(equipment);
        syncPurchaserFields(equipment);
    }

    private void normalizeHolder(Equipment equipment) {
        if (equipment.getCurrentHolderUserId() != null) {
            User user = userRepository.findById(equipment.getCurrentHolderUserId());
            if (user == null || Boolean.FALSE.equals(user.getStatus())) {
                throw new IllegalArgumentException("持有人不存在或已禁用");
            }
            equipment.setCurrentHolderType("EMPLOYEE");
            equipment.setCurrentHolderName(getUserDisplayName(user));
            return;
        }
        if (equipment.getCurrentHolderName() == null || equipment.getCurrentHolderName().trim().isEmpty()) {
            equipment.setCurrentHolderType(null);
            equipment.setCurrentHolderUserId(null);
            equipment.setCurrentHolderName(null);
        }
    }

    private void syncHolderFields(Equipment equipment) {
        equipmentRepository.update(null, new UpdateWrapper<Equipment>()
                .eq("id", equipment.getId())
                .set("current_holder_type", equipment.getCurrentHolderType())
                .set("current_holder_user_id", equipment.getCurrentHolderUserId())
                .set("current_holder_name", equipment.getCurrentHolderName()));
    }

    /**
     * 购买方是用户选择而不是自由文本：任何请求中的 purchaser 名称都不作为写入依据。
     */
    private void normalizePurchaserForAdd(Equipment equipment) {
        Long purchaserUserId = equipment.getPurchaserUserId();
        if (purchaserUserId == null) {
            equipment.setPurchaser(null);
            return;
        }
        User user = userRepository.findById(purchaserUserId);
        if (user == null || Boolean.FALSE.equals(user.getStatus())) {
            throw new IllegalArgumentException("购买方用户不存在或已禁用");
        }
        equipment.setPurchaser(getUserDisplayName(user));
    }

    /**
     * 旧设备关联的用户后来被停用时允许保留该历史关联；新增或改选只能使用启用用户。
     */
    private void normalizePurchaserForUpdate(Equipment equipment, Equipment exist) {
        Long purchaserUserId = equipment.getPurchaserUserId();
        if (purchaserUserId == null) {
            equipment.setPurchaser(null);
            return;
        }
        User user = userRepository.findById(purchaserUserId);
        if (user == null) {
            throw new IllegalArgumentException("购买方用户不存在");
        }
        boolean retainedInactiveUser = Boolean.FALSE.equals(user.getStatus())
                && purchaserUserId.equals(exist.getPurchaserUserId());
        if (Boolean.FALSE.equals(user.getStatus()) && !retainedInactiveUser) {
            throw new IllegalArgumentException("购买方用户已禁用，请选择启用用户");
        }
        equipment.setPurchaser(retainedInactiveUser && exist.getPurchaser() != null
                ? exist.getPurchaser()
                : getUserDisplayName(user));
    }

    private void syncPurchaserFields(Equipment equipment) {
        equipmentRepository.update(null, new UpdateWrapper<Equipment>()
                .eq("id", equipment.getId())
                .set("purchaser_user_id", equipment.getPurchaserUserId())
                .set("purchaser", equipment.getPurchaser()));
    }

    private String getUserDisplayName(User user) {
        return user.getName() != null && !user.getName().trim().isEmpty()
                ? user.getName()
                : user.getUsername();
    }

    /** 软删除设备 */
    @Transactional
    public void delete(Long id) {
        Equipment equipment = equipmentRepository.findByIdForUpdate(id);
        if (equipment == null) {
            throw new IllegalArgumentException("设备不存在");
        }
        if (EquipmentStatusRules.isSold(equipment.getStatus())) {
            throw new IllegalArgumentException("已卖出设备保留为历史档案，不可删除");
        }
        equipmentRepository.deleteById(id);
    }

    /**
     * 公开查询可用设备（闲鱼客户用）。
     * 返回所有非删除、非维修中的设备，可选按日期范围过滤冲突订单。
     */
//    public List<Equipment> listAvailableForRange(LocalDate startDate, LocalDate endDate) {
//        LambdaQueryWrapper<Equipment> wrapper = new LambdaQueryWrapper<>();
//        wrapper.eq(Equipment::getDeleteStatus, false)
//                .ne(Equipment::getStatus, "MAINTENANCE");
//        List<Equipment> list = equipmentRepository.selectList(wrapper);
//
//        if (startDate != null && endDate != null) {
//            list = list.stream()
//                    .filter(e -> isAvailableInRangeWithShipping(e.getId(), startDate, endDate))
//                    .collect(Collectors.toList());
//        }
//
//        fillCategoryNames(list);
//        list.forEach(e -> {
//            if (e.getSn() != null && e.getSn().length() > 4) {
//                e.setSn(e.getSn().substring(0, e.getSn().length() - 4) + "****");
//            }
//            e.setStatus(null);
//        });
//        return list;
//    }

    /**
     * 公开查询可用设备按分类统计（闲鱼客户用）。
     * 返回分类名称 → 可用设备数量。
     */
    public List<Map<String, Object>> countAvailableByCategory(LocalDate startDate, LocalDate endDate) {
        LambdaQueryWrapper<Equipment> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Equipment::getDeleteStatus, false)
                .ne(Equipment::getStatus, "MAINTENANCE")
                .ne(Equipment::getStatus, EquipmentStatusRules.BROKEN)
                .ne(Equipment::getStatus, EquipmentStatusRules.DISABLED)
                .ne(Equipment::getStatus, EquipmentStatusRules.SOLD);
        List<Equipment> list = equipmentRepository.selectList(wrapper).stream()
                .filter(e -> EquipmentStatusRules.isAssignable(e.getStatus()))
                .collect(Collectors.toList());

        if (startDate != null && endDate != null) {
            list = list.stream()
                    .filter(e -> isAvailableInRangeWithShipping(e.getId(), startDate, endDate))
                    .collect(Collectors.toList());
        }

        fillCategoryNames(list);

        Map<String, Long> countMap = list.stream()
                .collect(Collectors.groupingBy(
                        e -> e.getCategoryName() != null ? e.getCategoryName() : "未分类",
                        Collectors.counting()
                ));

        List<Map<String, Object>> result = new ArrayList<>();
        for (Map.Entry<String, Long> entry : countMap.entrySet()) {
            Map<String, Object> item = new HashMap<>();
            item.put("name", entry.getKey());
            item.put("count", entry.getValue());
            result.add(item);
        }

        // 取出第一个设备的 price 作为参考价（同分类取第一个）
        Map<String, Equipment> firstOfCategory = list.stream()
                .filter(e -> e.getCategoryName() != null)
                .collect(Collectors.toMap(
                        Equipment::getCategoryName,
                        e -> e,
                        (a, b) -> a
                ));
        for (Map<String, Object> item : result) {
            Equipment eq = firstOfCategory.get(item.get("name"));
            if (eq != null) {
                item.put("equipmentId", eq.getId());
                if (eq.getPrice() != null) {
                    item.put("price", eq.getPrice());
                }
            }
        }

        return result;
    }

    /**
     * 查询每台设备的可用性（订单表单用）。
     * 返回所有非删除、非禁用设备（含维修中），每台带 available 布尔值和 status。
     * @param startDate 查询起始日（前端应为 租赁开始日 - 发货时效）
     * @param endDate   查询截止日（前端应为 租赁结束日 + 退货时效）
     * @param excludeOrderId 编辑时传入当前订单ID，排除自身时间窗口的冲突
     */
    public List<Map<String, Object>> getAvailability(LocalDate startDate, LocalDate endDate, Long excludeOrderId) {
        LambdaQueryWrapper<Equipment> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Equipment::getDeleteStatus, false)
                .ne(Equipment::getStatus, EquipmentStatusRules.MAINTENANCE)
                .ne(Equipment::getStatus, EquipmentStatusRules.BROKEN)
                .ne(Equipment::getStatus, EquipmentStatusRules.DISABLED)
                .ne(Equipment::getStatus, EquipmentStatusRules.SOLD);
        List<Equipment> list = equipmentRepository.selectList(wrapper).stream()
                .filter(e -> EquipmentStatusRules.isAssignable(e.getStatus()))
                .collect(Collectors.toList());
        EquipmentRentalStatusPolicy.attach(list, orderRepository);
        fillCategoryNames(list);

        List<Map<String, Object>> result = new ArrayList<>();
        for (Equipment e : list) {
            Map<String, Object> item = new HashMap<>();
            item.put("id", e.getId());
            item.put("name", e.getName());
            item.put("sn", e.getSn());
            item.put("categoryId", e.getCategoryId());
            item.put("categoryName", e.getCategoryName());
            item.put("price", e.getPrice());
            item.put("status", e.getStatus());
            item.put("rentalStatus", e.getRentalStatus());
            boolean available = !"MAINTENANCE".equals(e.getStatus())
                    && isAvailableInRangeWithShipping(e.getId(), startDate, endDate, excludeOrderId);
            item.put("available", available);
            result.add(item);
        }
        return result;
    }

    /** 切换设备状态 */
    @Transactional
    public void toggleStatus(Long id, String status) {
        Equipment exist = equipmentRepository.findByIdForUpdate(id);
        if (exist == null) {
            throw new IllegalArgumentException("设备不存在");
        }
        String targetStatus = EquipmentStatusRules.requireKnown(status);
        if (EquipmentStatusRules.isSold(exist.getStatus()) || EquipmentStatusRules.isSold(targetStatus)) {
            throw new IllegalArgumentException("已卖出状态仅能通过卖出流程变更");
        }
        targetStatus = EquipmentRentalStatusPolicy.requireWritable(targetStatus, exist.getStatus(),
                EquipmentRentalStatusPolicy.current(orderRepository, id));
        exist.setStatus(targetStatus);
        equipmentRepository.updateById(exist);
    }

    // ═══════════════════════════════════════════════
    //  私有方法
    // ═══════════════════════════════════════════════

    /** 构建分页查询条件 */
    private LambdaQueryWrapper<Equipment> buildPageWrapper(PageDTO dto) {
        LambdaQueryWrapper<Equipment> wrapper = new LambdaQueryWrapper<>();
        if (dto.getKeyword() != null && !dto.getKeyword().isEmpty()) {
            wrapper.and(w -> w.like(Equipment::getSn, dto.getKeyword())
                    .or().like(Equipment::getName, dto.getKeyword()));
        }
        if (dto.getCategoryId() != null) {
            wrapper.eq(Equipment::getCategoryId, dto.getCategoryId());
        }
        if (dto.getStatus() != null && !dto.getStatus().isEmpty()) {
            if (EquipmentStatusRules.AVAILABLE.equals(dto.getStatus()) || EquipmentStatusRules.RENTED.equals(dto.getStatus())) {
                wrapper.in(Equipment::getStatus, EquipmentStatusRules.AVAILABLE, EquipmentStatusRules.RENTED);
            } else {
                wrapper.eq(Equipment::getStatus, dto.getStatus());
            }
        }
        wrapper.eq(Equipment::getDeleteStatus, false);
        // The archive ledger includes SOLD; candidate and availability queries remain inventory-only.
        wrapper.orderByDesc(Equipment::getCreateTime);
        return wrapper;
    }

    private void rejectSoldWrite(String status) {
        if (EquipmentStatusRules.isSold(status)) {
            throw new IllegalArgumentException("卖出状态仅能通过设备卖出流程设置");
        }
    }

    /** 批量填充设备的分类名称 */
    private void fillCategoryNames(List<Equipment> equipmentList) {
        if (equipmentList.isEmpty()) return;
        List<Category> categories = categoryRepository.selectList(null);
        Map<Long, String> categoryMap = categories.stream()
                .collect(Collectors.toMap(Category::getId, Category::getName, (a, b) -> a));
        equipmentList.forEach(e -> e.setCategoryName(categoryMap.get(e.getCategoryId())));
    }

    /** 检查设备在指定日期范围内是否可用（无冲突订单） */
    private boolean isAvailableInRange(Long equipmentId, LocalDate startDate, LocalDate endDate) {
        LambdaQueryWrapper<RentalOrder> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(RentalOrder::getEquipmentId, equipmentId)
                .in(RentalOrder::getStatus, OrderStatusRules.scheduleOccupyingStatuses())
                .eq(RentalOrder::getDeleteStatus, false)
                .le(RentalOrder::getStartDate, endDate)
                .ge(RentalOrder::getEndDate, startDate);
        return orderRepository.selectCount(wrapper) == 0;
    }

    /** 公开查询用：考虑快递时间的可用性检查（含发货准备期和退货期） */
    private boolean isAvailableInRangeWithShipping(Long equipmentId, LocalDate startDate, LocalDate endDate) {
        return isAvailableInRangeWithShipping(equipmentId, startDate, endDate, null);
    }

    /** 供自动绑机等服务复用：按现有发货/归还缓冲规则判断档期。 */
    public boolean isAvailableWithShipping(Long equipmentId, LocalDate startDate, LocalDate endDate) {
        if (equipmentId == null || startDate == null || endDate == null || endDate.isBefore(startDate)) {
            return false;
        }
        return isAvailableInRangeWithShipping(equipmentId, startDate, endDate, null);
    }

    /**
     * 自动绑机锁内重查。调用方必须先锁定对应设备行并处于事务中；
     * 订单查询使用 FOR UPDATE 当前读，能看到等待设备锁期间已经提交的新订单。
     */
    public boolean isAvailableWithShippingForUpdate(Long equipmentId, LocalDate startDate, LocalDate endDate) {
        if (equipmentId == null || startDate == null || endDate == null || endDate.isBefore(startDate)) {
            return false;
        }
        return hasNoShippingConflict(
                orderRepository.findSchedulingOrdersForUpdate(equipmentId), startDate, endDate);
    }

    /** 公开查询用：考虑快递时间的可用性检查，可排除指定订单ID（编辑时避免自冲突） */
    private boolean isAvailableInRangeWithShipping(Long equipmentId, LocalDate startDate, LocalDate endDate, Long excludeOrderId) {
        LambdaQueryWrapper<RentalOrder> wrapper = new LambdaQueryWrapper<>();
        // 与推荐、保存校验和排机优化共用同一占档边界：仅确认后的履约状态占档。
        wrapper.eq(RentalOrder::getEquipmentId, equipmentId)
                .eq(RentalOrder::getDeleteStatus, false)
                .ne(excludeOrderId != null, RentalOrder::getId, excludeOrderId)
                .and(scheduling -> scheduling
                        .in(RentalOrder::getStatus, OrderStatusRules.scheduleOccupyingStatuses())
                        .or(sources -> sources
                                .isNotNull(RentalOrder::getDirectShipToOrderId)
                                .lt(RentalOrder::getEndDate, endDate)
                                .apply("EXISTS (SELECT 1 FROM rental_order direct_target "
                                                + "WHERE direct_target.id = rental_order.direct_ship_to_order_id "
                                                + "AND direct_target.equipment_id = {0} "
                                                + "AND direct_target.delete_status = 0 "
                                                + "AND direct_target.start_date > {1})",
                                        equipmentId, startDate))
                        .or(targets -> targets.apply(
                                "id IN (SELECT direct_source.direct_ship_to_order_id FROM rental_order direct_source "
                                        + "WHERE direct_source.delete_status = 0 "
                                        + "AND direct_source.equipment_id = {0} "
                                        + "AND direct_source.direct_ship_to_order_id IS NOT NULL "
                                        + "AND direct_source.end_date < {1} "
                                        + "AND EXISTS (SELECT 1 FROM rental_order direct_target "
                                        + "WHERE direct_target.id = direct_source.direct_ship_to_order_id "
                                        + "AND direct_target.equipment_id = {0} "
                                        + "AND direct_target.delete_status = 0 "
                                        + "AND direct_target.start_date > {2}))",
                                equipmentId, endDate, startDate)));
        List<RentalOrder> orders = orderRepository.selectList(wrapper);
        return hasNoShippingConflict(orders, startDate, endDate);
    }

    private boolean hasNoShippingConflict(List<RentalOrder> orders, LocalDate startDate, LocalDate endDate) {
        if (orders == null || orders.isEmpty()) return true;
        boolean rentalOrShippingConflict = orders.stream().anyMatch(order -> {
            if (!OrderStatusRules.occupiesSchedule(order.getStatus())) return false;
            Integer sendDays = order.getSendEstimateDays() != null ? order.getSendEstimateDays() : 0;
            Integer returnDays = order.getReturnEstimateDays() != null ? order.getReturnEstimateDays() : 0;
            // 确认后占档状态：发货期+租赁期+退货期全算；PENDING 已在上方过滤。
            LocalDate extStart = order.getStartDate().minusDays(sendDays);
            LocalDate extEnd = order.getEndDate().plusDays(returnDays);
            return !endDate.isBefore(extStart) && !startDate.isAfter(extEnd);
        });
        if (rentalOrShippingConflict) return false;

        Map<Long, RentalOrder> byId = orders.stream()
                .filter(order -> order != null && order.getId() != null)
                .collect(Collectors.toMap(RentalOrder::getId, order -> order, (first, ignored) -> first));
        for (RentalOrder source : orders) {
            if (source == null || source.getDirectShipToOrderId() == null) continue;
            RentalOrder target = byId.get(source.getDirectShipToOrderId());
            if (!DirectShipHandoffPolicy.isExecutedDirectShipLink(source, target)) continue;
            LocalDate gapStart = source.getEndDate().plusDays(1);
            LocalDate gapEnd = target.getStartDate().minusDays(1);
            if (!gapEnd.isBefore(startDate) && !gapStart.isAfter(endDate)) return false;
        }
        return true;
    }
}
