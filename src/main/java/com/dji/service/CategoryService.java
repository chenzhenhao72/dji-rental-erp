package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.dji.common.PageDTO;
import com.dji.common.PageVO;
import com.dji.common.dto.CategoryDTO;
import com.dji.entity.Category;
import com.dji.entity.Promoter;
import com.dji.repository.CategoryRepository;
import com.dji.repository.PromoterRepository;
import lombok.RequiredArgsConstructor;
import cn.hutool.core.bean.BeanUtil;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 设备分类服务
 * <p>管理 eq_category 表的增删改查和分页查询。</p>
 */
@Service
@RequiredArgsConstructor
public class CategoryService {

    private final CategoryRepository categoryRepository;
    private final PromoterRepository promoterRepository;

    /** 分页查询，支持按名称/编码模糊搜索 */
    public PageVO<Category> page(PageDTO dto) {
        Page<Category> page = new Page<>(dto.getCurrent(), dto.getSize());
        LambdaQueryWrapper<Category> wrapper = new LambdaQueryWrapper<>();
        if (dto.getKeyword() != null && !dto.getKeyword().isEmpty()) {
            wrapper.like(Category::getName, dto.getKeyword())
                    .or()
                    .like(Category::getCode, dto.getKeyword());
        }
        wrapper.eq(Category::getDeleteStatus, false);
        wrapper.orderByAsc(Category::getSort);
        Page<Category> result = categoryRepository.selectPage(page, wrapper);
        return PageVO.of(result);
    }

    /** 查询全部可用分类列表（含运行时计算的押金金额） */
    public List<Category> list() {
        LambdaQueryWrapper<Category> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Category::getDeleteStatus, false);
        wrapper.orderByAsc(Category::getSort);
        List<Category> list = categoryRepository.selectList(wrapper);
        for (Category c : list) {
            if (c.getName() != null && c.getName().contains("全能")) {
                c.setDepositAmount(BigDecimal.valueOf(4148));
            } else {
                c.setDepositAmount(BigDecimal.valueOf(3348));
            }
        }
        return list;
    }

    /** 按 ID 查询单个分类 */
    public Category getById(Long id) {
        return categoryRepository.findById(id);
    }

    /** 新增分类（DTO 版本） */
    @Transactional
    public void add(CategoryDTO dto) {
        Category category = toEntity(dto);
        add(category);
    }

    /** 更新分类（DTO 版本） */
    @Transactional
    public void update(CategoryDTO dto) {
        Category category = toEntity(dto);
        category.setId(dto.getId());
        update(category);
    }

    private Category toEntity(CategoryDTO dto) {
        Category category = new Category();
        BeanUtil.copyProperties(dto, category);
        return category;
    }

    /** 新增分类，编码不可重复 */
    @Transactional
    public void add(Category category) {
        Category exist = categoryRepository.findByCode(category.getCode());
        if (exist != null) {
            throw new IllegalArgumentException("分类编码已存在");
        }
        categoryRepository.insert(category);
    }

    /** 更新分类，编码不可与其他分类冲突 */
    @Transactional
    public void update(Category category) {
        Category exist = categoryRepository.findById(category.getId());
        if (exist == null) {
            throw new IllegalArgumentException("分类不存在");
        }
        // 检查编码是否被其他分类占用
        LambdaQueryWrapper<Category> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Category::getCode, category.getCode())
                .ne(Category::getId, category.getId())
                .eq(Category::getDeleteStatus, false);
        if (categoryRepository.selectCount(wrapper) > 0) {
            throw new IllegalArgumentException("分类编码已存在");
        }
        categoryRepository.updateById(category);
    }

    /** 软删除分类 */
    @Transactional
    public void delete(Long id) {
        if (categoryRepository.selectById(id) == null) {
            throw new IllegalArgumentException("分类不存在");
        }
        categoryRepository.deleteById(id);
    }

    /** 启用/禁用分类 */
    @Transactional
    public void toggleStatus(Long id, Boolean status) {
        Category exist = categoryRepository.findById(id);
        if (exist == null) {
            throw new IllegalArgumentException("分类不存在");
        }
        exist.setStatus(status);
        categoryRepository.updateById(exist);
    }

    /** 根据分类和天数计算租赁价格（线性插值，支持推广码自动涨价） */
    public Map<String, Object> calcPrice(Long categoryId, Integer days) {
        return calcPrice(categoryId, days, null);
    }

    /** 根据分类和天数计算租赁价格，可选推广码自动涨价 */
    public Map<String, Object> calcPrice(Long categoryId, Integer days, String promoterCode) {
        Map<String, Object> zero = new HashMap<>();
        zero.put("total", BigDecimal.ZERO);
        zero.put("daily", BigDecimal.ZERO);
        zero.put("baseTotal", BigDecimal.ZERO);
        zero.put("baseDaily", BigDecimal.ZERO);
        if (days == null || days < 1) return zero;
        Category c = categoryRepository.findById(categoryId);
        if (c == null) return zero;

        List<Anchor> anchors = new ArrayList<>();
        if (c.getPrice1d() != null) anchors.add(new Anchor(1, c.getPrice1d()));
        if (c.getPrice3d() != null) anchors.add(new Anchor(3, c.getPrice3d()));
        if (c.getPrice7d() != null) anchors.add(new Anchor(7, c.getPrice7d()));
        if (c.getPrice14d() != null) anchors.add(new Anchor(14, c.getPrice14d()));
        if (c.getPrice30d() != null) anchors.add(new Anchor(30, c.getPrice30d()));
        if (anchors.isEmpty()) return zero;

        BigDecimal total = null;
        for (Anchor a : anchors) {
            if (a.day == days) { total = a.price; break; }
        }
        if (total == null) {
            Anchor prev = anchors.get(0);
            for (int i = 1; i < anchors.size(); i++) {
                Anchor next = anchors.get(i);
                if (days < next.day) {
                    BigDecimal diff = next.price.subtract(prev.price);
                    BigDecimal ratio = BigDecimal.valueOf(days - prev.day)
                            .divide(BigDecimal.valueOf(next.day - prev.day), 10, RoundingMode.HALF_UP);
                    total = prev.price.add(diff.multiply(ratio));
                    break;
                }
                prev = next;
            }
            if (total == null) {
                Anchor last = anchors.get(anchors.size() - 1);
                BigDecimal dailyRate = last.price.divide(BigDecimal.valueOf(last.day), 10, RoundingMode.HALF_UP);
                total = dailyRate.multiply(BigDecimal.valueOf(days));
            }
        }

        BigDecimal baseTotal = total.setScale(2, RoundingMode.HALF_UP);
        BigDecimal baseDaily = baseTotal.divide(BigDecimal.valueOf(days), 2, RoundingMode.HALF_UP);

        // 如有推广码，应用涨价比例
        BigDecimal markupRate = BigDecimal.ZERO;
        if (promoterCode != null && !promoterCode.isEmpty()) {
            Promoter promoter = promoterRepository.selectOne(
                    new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<Promoter>()
                            .eq(Promoter::getCode, promoterCode.trim())
                            .eq(Promoter::getStatus, 1)
                            .eq(Promoter::getDeleteStatus, false)
                            .last("LIMIT 1"));
            if (promoter != null && promoter.getMarkupRate() != null) {
                markupRate = promoter.getMarkupRate();
            }
        }

        BigDecimal finalTotal = baseTotal;
        BigDecimal finalDaily = baseDaily;
        if (markupRate.compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal markupFactor = BigDecimal.ONE.add(markupRate);
            finalTotal = baseTotal.multiply(markupFactor).setScale(2, RoundingMode.HALF_UP);
            finalDaily = finalTotal.divide(BigDecimal.valueOf(days), 2, RoundingMode.HALF_UP);
        }

        Map<String, Object> result = new HashMap<>();
        result.put("total", finalTotal);
        result.put("daily", finalDaily);
        result.put("baseTotal", baseTotal);
        result.put("baseDaily", baseDaily);
        result.put("markupRate", markupRate);
        return result;
    }

    private static class Anchor {
        final int day;
        final BigDecimal price;
        Anchor(int day, BigDecimal price) { this.day = day; this.price = price; }
    }
}
