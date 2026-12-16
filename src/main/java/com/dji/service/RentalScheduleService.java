package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.common.dto.RentalScheduleDTO;
import com.dji.entity.RentalOrder;
import com.dji.entity.RentalSchedule;
import com.dji.repository.RentalOrderRepository;
import com.dji.repository.RentalScheduleRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

/**
 * 租赁排期服务
 * <p>管理设备租赁排期表（eq_rental_schedule），包括排期增删改查和冲突检测。</p>
 */
@Service
@RequiredArgsConstructor
public class RentalScheduleService {

    private static final Logger log = LoggerFactory.getLogger(RentalScheduleService.class);
    private final RentalScheduleRepository repository;
    private final RentalOrderRepository orderRepository;

    /** 查询指定设备即将到来的排期 */
    public List<RentalSchedule> getByEquipmentId(Long equipmentId) {
        LocalDate today = LocalDate.now();
        return repository.findUpcomingByEquipmentId(equipmentId, today);
    }

    /** 查询指定设备在日期范围内的排期 */
    public List<RentalSchedule> getByEquipmentIdAndDateRange(Long equipmentId, LocalDate startDate, LocalDate endDate) {
        return repository.findByEquipmentIdAndDateRange(equipmentId, startDate, endDate);
    }

    /** 新增排期（DTO 版本），自动检测时间冲突 */
    @Transactional
    public void add(RentalScheduleDTO dto) {
        RentalSchedule schedule = new RentalSchedule();
        schedule.setEquipmentId(dto.getEquipmentId());
        schedule.setStartDate(dto.getStartDate());
        schedule.setEndDate(dto.getEndDate());
        schedule.setType(dto.getType());
        schedule.setStatus(dto.getStatus());
        schedule.setCustomerName(dto.getCustomerName());
        schedule.setCustomerMobile(dto.getCustomerMobile());
        schedule.setPrice(dto.getPrice());
        schedule.setDeposit(dto.getDeposit());
        schedule.setRemark(dto.getRemark());
        add(schedule);
    }

    /** 更新排期（DTO 版本），自动检测时间冲突 */
    @Transactional
    public void update(RentalScheduleDTO dto) {
        RentalSchedule schedule = new RentalSchedule();
        schedule.setId(dto.getId());
        schedule.setEquipmentId(dto.getEquipmentId());
        schedule.setStartDate(dto.getStartDate());
        schedule.setEndDate(dto.getEndDate());
        schedule.setType(dto.getType());
        schedule.setStatus(dto.getStatus());
        schedule.setCustomerName(dto.getCustomerName());
        schedule.setCustomerMobile(dto.getCustomerMobile());
        schedule.setPrice(dto.getPrice());
        schedule.setDeposit(dto.getDeposit());
        schedule.setRemark(dto.getRemark());
        update(schedule);
    }

    /** 新增排期，自动检测时间冲突 */
    @Transactional
    public void add(RentalSchedule schedule) {
        checkOrderConflict(schedule.getEquipmentId(), schedule.getStartDate(), schedule.getEndDate(), null);
        repository.insert(schedule);
    }

    /** 更新排期，自动检测时间冲突（排除自身） */
    @Transactional
    public void update(RentalSchedule schedule) {
        RentalSchedule exist = repository.findById(schedule.getId());
        if (exist == null) {
            throw new IllegalArgumentException("记录不存在");
        }
        checkOrderConflict(schedule.getEquipmentId(), schedule.getStartDate(), schedule.getEndDate(), schedule.getId());
        repository.updateById(schedule);
    }

    @Transactional
    public void delete(Long id) {
        if (repository.selectById(id) == null) {
            throw new IllegalArgumentException("记录不存在");
        }
        repository.deleteById(id);
    }

    @Transactional
    public void updateStatus(Long id, String status) {
        RentalSchedule exist = repository.findById(id);
        if (exist == null) {
            throw new IllegalArgumentException("记录不存在");
        }
        exist.setStatus(status);
        repository.updateById(exist);
    }

    /** 检查设备在指定时间段是否可用（排期 + 订单都不冲突） */
    public boolean isAvailable(Long equipmentId, LocalDate startDate, LocalDate endDate) {
        List<RentalSchedule> schedules = repository.findByEquipmentIdAndDateRange(equipmentId, startDate, endDate);
        long orderCount = countConflictOrders(equipmentId, startDate, endDate, null);
        return schedules.isEmpty() && orderCount == 0;
    }

    // ═══════════════════════════════════════════════════════════
    //  私有方法
    // ═══════════════════════════════════════════════════════════

    /**
     * 检查租赁订单时间冲突。
     * <p>逻辑：同一设备已有非取消/非完成状态的订单，且时间范围与[startDate, endDate]有重叠。</p>
     *
     * @param excludeId 排除的订单ID（更新时排除自身），为 null 则不排除
     */
    private void checkOrderConflict(Long equipmentId, LocalDate startDate, LocalDate endDate, Long excludeId) {
        long count = countConflictOrders(equipmentId, startDate, endDate, excludeId);
        if (count > 0) {
            throw new IllegalArgumentException("该时间段已有租赁订单，请选择其他日期");
        }
    }

    /** 统计冲突订单数量 */
    private long countConflictOrders(Long equipmentId, LocalDate startDate, LocalDate endDate, Long excludeId) {
        LambdaQueryWrapper<RentalOrder> wrapper = buildConflictWrapper(equipmentId, startDate, endDate);
        if (excludeId != null) {
            wrapper.ne(RentalOrder::getId, excludeId);
        }
        return orderRepository.selectCount(wrapper);
    }

    /** 构建时间冲突查询条件 */
    private LambdaQueryWrapper<RentalOrder> buildConflictWrapper(Long equipmentId, LocalDate startDate, LocalDate endDate) {
        LambdaQueryWrapper<RentalOrder> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(RentalOrder::getEquipmentId, equipmentId)
                .in(RentalOrder::getStatus, com.dji.common.OrderStatusRules.scheduleOccupyingStatuses())
                .le(RentalOrder::getStartDate, endDate)
                .ge(RentalOrder::getEndDate, startDate);
        return wrapper;
    }
}
