package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.dji.common.PageDTO;
import com.dji.common.PageVO;
import com.dji.common.dto.PromoterDTO;
import com.dji.common.util.PasswordEncoder;
import com.dji.entity.Promoter;
import com.dji.entity.RentalOrder;
import com.dji.repository.PromoterRepository;
import com.dji.repository.RentalOrderRepository;
import cn.hutool.core.bean.BeanUtil;
import lombok.RequiredArgsConstructor;

import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class PromoterService {

    private final PromoterRepository promoterRepository;
    private final RentalOrderRepository rentalOrderRepository;
    private final PasswordEncoder passwordEncoder;

    public PageVO<Promoter> page(PageDTO dto) {
        Page<Promoter> page = new Page<>(dto.getCurrent(), dto.getSize());
        LambdaQueryWrapper<Promoter> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Promoter::getDeleteStatus, false);
        if (dto.getKeyword() != null && !dto.getKeyword().isEmpty()) {
            wrapper.and(w -> w.like(Promoter::getName, dto.getKeyword())
                    .or().like(Promoter::getPhone, dto.getKeyword())
                    .or().like(Promoter::getCode, dto.getKeyword()));
        }
        wrapper.orderByDesc(Promoter::getCreateTime);
        Page<Promoter> result = promoterRepository.selectPage(page, wrapper);
        return PageVO.of(result);
    }

    public Promoter getById(Long id) {
        return promoterRepository.selectById(id);
    }

    public Promoter findByCode(String code) {
        if (code == null || code.trim().isEmpty()) return null;
        LambdaQueryWrapper<Promoter> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Promoter::getCode, code.trim())
                .eq(Promoter::getStatus, 1)
                .eq(Promoter::getDeleteStatus, false)
                .last("LIMIT 1");
        return promoterRepository.selectOne(wrapper);
    }

    /** 根据推广编号 + 查询密码验证（支持 BCrypt 与旧明文迁移） */
    public Promoter findByCodeAndPassword(String code, String password) {
        if (code == null || code.trim().isEmpty() || password == null) return null;
        Promoter promoter = findByCode(code);
        if (promoter == null) return null;
        String stored = promoter.getQueryPassword();
        if (stored == null || stored.isEmpty()) return null;
        if (isBcrypt(stored)) {
            if (!passwordEncoder.matches(password, stored)) return null;
            return promoter;
        }
        // 旧明文：比对成功后升级为 BCrypt
        if (!stored.equals(password)) return null;
        promoter.setQueryPassword(passwordEncoder.encode(password));
        promoterRepository.updateById(promoter);
        return promoter;
    }

    private boolean isBcrypt(String value) {
        return value.startsWith("$2a$") || value.startsWith("$2b$") || value.startsWith("$2y$");
    }

    @Transactional
    public void add(PromoterDTO dto) {
        if (dto.getCode() == null || dto.getCode().trim().isEmpty()) {
            throw new RuntimeException("推广编号不能为空");
        }
        if (dto.getName() == null || dto.getName().trim().isEmpty()) {
            throw new RuntimeException("推广员姓名不能为空");
        }
        if (dto.getMarkupRate() == null || dto.getMarkupRate().compareTo(BigDecimal.ZERO) < 0) {
            throw new RuntimeException("涨价比例不能为负数");
        }
        if (dto.getCommissionRate() == null || dto.getCommissionRate().compareTo(BigDecimal.ZERO) < 0) {
            throw new RuntimeException("佣金比例不能为负数");
        }
        LambdaQueryWrapper<Promoter> dup = new LambdaQueryWrapper<>();
        dup.eq(Promoter::getCode, dto.getCode().trim())
                .eq(Promoter::getDeleteStatus, false);
        if (promoterRepository.selectCount(dup) > 0) {
            throw new RuntimeException("推广编号已存在: " + dto.getCode());
        }
        Promoter entity = new Promoter();
        BeanUtil.copyProperties(dto, entity);
        entity.setCode(dto.getCode().trim());
        entity.setName(dto.getName().trim());
        if (entity.getStatus() == null) {
            entity.setStatus(1);
        }
        if (dto.getQueryPassword() != null && !dto.getQueryPassword().isEmpty()) {
            entity.setQueryPassword(passwordEncoder.encode(dto.getQueryPassword()));
        }
        promoterRepository.insert(entity);
    }

    @Transactional
    public void update(PromoterDTO dto) {
        if (dto.getId() == null) {
            throw new RuntimeException("推广员ID不能为空");
        }
        Promoter exist = promoterRepository.selectById(dto.getId());
        if (exist == null) {
            throw new RuntimeException("推广员不存在 (ID=" + dto.getId() + ")");
        }
        if (dto.getCode() != null && !dto.getCode().trim().isEmpty()
                && !dto.getCode().trim().equals(exist.getCode())) {
            LambdaQueryWrapper<Promoter> dup = new LambdaQueryWrapper<>();
            dup.eq(Promoter::getCode, dto.getCode().trim())
                    .eq(Promoter::getDeleteStatus, false)
                    .ne(Promoter::getId, dto.getId());
            if (promoterRepository.selectCount(dup) > 0) {
                throw new RuntimeException("推广编号已存在: " + dto.getCode());
            }
        }
        if (dto.getMarkupRate() != null && dto.getMarkupRate().compareTo(BigDecimal.ZERO) < 0) {
            throw new RuntimeException("涨价比例不能为负数");
        }
        if (dto.getCommissionRate() != null && dto.getCommissionRate().compareTo(BigDecimal.ZERO) < 0) {
            throw new RuntimeException("佣金比例不能为负数");
        }
        Promoter entity = new Promoter();
        BeanUtil.copyProperties(dto, entity, "queryPassword");
        if (entity.getCode() != null) entity.setCode(entity.getCode().trim());
        if (entity.getName() != null) entity.setName(entity.getName().trim());
        if (dto.getQueryPassword() != null && !dto.getQueryPassword().trim().isEmpty()) {
            entity.setQueryPassword(passwordEncoder.encode(dto.getQueryPassword().trim()));
        } else {
            entity.setQueryPassword(exist.getQueryPassword());
        }
        promoterRepository.updateById(entity);
    }

    /** 验证推广编号 + 密码，返回推广员 */
    public Promoter authenticate(String code, String password) {
        Promoter promoter = findByCodeAndPassword(code, password);
        if (promoter == null) {
            Promoter byCode = findByCode(code);
            if (byCode == null) {
                throw new IllegalArgumentException("推广编号不存在");
            }
            throw new IllegalArgumentException("查询密码错误");
        }
        return promoter;
    }

    /** 根据推广编号查询该推广员的订单（分页，需密码验证） */
    public PageVO<Map<String, Object>> queryOrdersByCode(String code, String password, Long current, Long size) {
        Promoter promoter = authenticate(code, password);
        Page<RentalOrder> page = new Page<>(current, size);
        LambdaQueryWrapper<RentalOrder> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(RentalOrder::getPromoterId, promoter.getId())
               .eq(RentalOrder::getDeleteStatus, false)
               .orderByDesc(RentalOrder::getCreateTime);
        Page<RentalOrder> result = rentalOrderRepository.selectPage(page, wrapper);
        List<Map<String, Object>> records = result.getRecords().stream().map(o -> {
            Map<String, Object> m = new HashMap<>();
            m.put("id", o.getId());
            m.put("orderNo", o.getOrderNo());
            m.put("equipmentName", o.getEquipmentName());
            m.put("customerName", o.getCustomerName());
            m.put("customerMobile", o.getCustomerMobile());
            m.put("startDate", o.getStartDate());
            m.put("endDate", o.getEndDate());
            m.put("rentalDays", o.getRentalDays());
            m.put("totalRentalFee", o.getTotalRentalFee());
            m.put("promoterCommission", o.getPromoterCommission());
            m.put("promoterCommissionRate", o.getPromoterCommissionRate());
            m.put("status", o.getStatus());
            m.put("createTime", o.getCreateTime());
            return m;
        }).collect(Collectors.toList());
        return PageVO.of(records, result.getTotal(), result.getCurrent(), result.getSize());
    }

    /** 推广员月度佣金汇总（需密码验证） */
    public List<Map<String, Object>> queryMonthlyCommission(String code, String password) {
        Promoter promoter = authenticate(code, password);
        return rentalOrderRepository.selectMonthlyCommissionByPromoterId(promoter.getId());
    }

    @Transactional
    public List<Promoter> list() {
        LambdaQueryWrapper<Promoter> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Promoter::getStatus, 1)
                .eq(Promoter::getDeleteStatus, false)
                .orderByAsc(Promoter::getName);
        return promoterRepository.selectList(wrapper);
    }

    @Transactional
    public void delete(Long id) {
        Long orderCount = rentalOrderRepository.selectCount(
                new LambdaQueryWrapper<RentalOrder>()
                        .eq(RentalOrder::getPromoterId, id)
                        .eq(RentalOrder::getDeleteStatus, false)
                        .last("LIMIT 1"));
        if (orderCount > 0) {
            throw new RuntimeException("该推广员存在关联订单，无法删除");
        }
        promoterRepository.deleteById(id);
    }
}
