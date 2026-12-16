package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.entity.Accessory;
import com.dji.entity.AccessoryCategory;
import com.dji.entity.Category;
import com.dji.repository.AccessoryCategoryRepository;
import com.dji.repository.AccessoryRepository;
import com.dji.repository.CategoryRepository;
import com.dji.repository.RentalOrderAccessoryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 配件档案服务：增删改查、适配机型维护、库存视图。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccessoryService {

    private final AccessoryRepository accessoryRepository;
    private final AccessoryCategoryRepository accessoryCategoryRepository;
    private final CategoryRepository categoryRepository;
    private final RentalOrderAccessoryRepository orderAccessoryRepository;
    private final AccessoryStockResolver stockResolver;

    /**
     * 配件列表，带库存与适配机型。
     *
     * @param keyword    名称或编号模糊匹配
     * @param categoryId 只看适配该机型的（含通用件）
     * @param onlyEnabled 只看启用中的
     */
    public List<Accessory> list(String keyword, Long categoryId, boolean onlyEnabled) {
        LambdaQueryWrapper<Accessory> wrapper = new LambdaQueryWrapper<Accessory>()
                .eq(Accessory::getDeleteStatus, false)
                .orderByAsc(Accessory::getId);
        if (StringUtils.hasText(keyword)) {
            String kw = keyword.trim();
            wrapper.and(w -> w.like(Accessory::getName, kw).or().like(Accessory::getSku, kw));
        }
        if (onlyEnabled) {
            wrapper.eq(Accessory::getStatus, true);
        }
        List<Accessory> list = accessoryRepository.selectList(wrapper);
        fillCategories(list);
        if (categoryId != null) {
            // 通用件对所有机型可选，所以不能只按关联表过滤
            list = list.stream()
                    .filter(a -> Boolean.TRUE.equals(a.getFitAll())
                            || (a.getCategoryIds() != null && a.getCategoryIds().contains(categoryId)))
                    .collect(Collectors.toList());
        }
        stockResolver.fillStock(list, null);
        return list;
    }

    /**
     * 订单表单用的可选配件。
     *
     * <p>必须传 excludeOrderId：编辑订单时，这张单自己已经占用的数量要从占用量里刨掉，
     * 否则运营只是把数量从 2 调到 3，界面上却显示可用量不够。</p>
     */
    public List<Accessory> optionsForOrder(Long categoryId, Long excludeOrderId) {
        List<Accessory> list = list(null, categoryId, true);
        stockResolver.fillStock(list, excludeOrderId);
        return list;
    }

    public Accessory detail(Long id) {
        Accessory accessory = accessoryRepository.findById(id);
        if (accessory == null) {
            throw new IllegalArgumentException("配件不存在");
        }
        List<Accessory> one = new ArrayList<>(Collections.singletonList(accessory));
        fillCategories(one);
        stockResolver.fillStock(one, null);
        return accessory;
    }

    @Transactional
    public void create(Accessory accessory) {
        normalize(accessory);
        accessoryRepository.insert(accessory);
        saveCategories(accessory.getId(), accessory);
    }

    @Transactional
    public void update(Accessory accessory) {
        Accessory exist = accessoryRepository.findById(accessory.getId());
        if (exist == null) {
            throw new IllegalArgumentException("配件不存在");
        }
        normalize(accessory);
        // 库存总数不能调到比当前占用还低，否则可用量算出来是负的，
        // 而那些订单是真实存在的，改档案不该让它们变成「超卖」
        int occupied = stockResolver.occupiedQty(
                Collections.singletonList(accessory.getId()), null).getOrDefault(accessory.getId(), 0);
        if (accessory.getTotalQty() < occupied) {
            throw new IllegalArgumentException(
                    "库存总数不能小于当前占用数量 " + occupied + "，请先处理占用中的订单");
        }
        accessoryRepository.updateById(accessory);
        saveCategories(accessory.getId(), accessory);
    }

    @Transactional
    public void delete(Long id) {
        // 有订单引用过就不能删：明细里虽然有名称快照，但删掉档案会让
        // 「按配件查历史订单」和库存统计断链，停用才是正确操作
        Long referenced = orderAccessoryRepository.selectCount(
                new LambdaQueryWrapper<com.dji.entity.RentalOrderAccessory>()
                        .eq(com.dji.entity.RentalOrderAccessory::getAccessoryId, id)
                        .eq(com.dji.entity.RentalOrderAccessory::getDeleteStatus, false));
        if (referenced != null && referenced > 0) {
            throw new IllegalArgumentException("该配件已被订单使用，不能删除；如需停止使用请改为「停用」");
        }
        accessoryRepository.deleteById(id);
        accessoryCategoryRepository.delete(new LambdaQueryWrapper<AccessoryCategory>()
                .eq(AccessoryCategory::getAccessoryId, id));
    }

    private void normalize(Accessory accessory) {
        if (!StringUtils.hasText(accessory.getName())) {
            throw new IllegalArgumentException("配件名称不能为空");
        }
        accessory.setName(accessory.getName().trim());
        if (accessory.getUnitPrice() == null || accessory.getUnitPrice().compareTo(BigDecimal.ZERO) < 0) {
            accessory.setUnitPrice(BigDecimal.ZERO);
        }
        if (accessory.getTotalQty() == null || accessory.getTotalQty() < 0) {
            accessory.setTotalQty(0);
        }
        if (accessory.getFitAll() == null) {
            accessory.setFitAll(true);
        }
        if (accessory.getStatus() == null) {
            accessory.setStatus(true);
        }
        if (Boolean.FALSE.equals(accessory.getFitAll())
                && (accessory.getCategoryIds() == null || accessory.getCategoryIds().isEmpty())) {
            throw new IllegalArgumentException("选择了「仅指定机型」，请至少勾选一个机型");
        }
    }

    /** 适配机型整体重建，不做增量比对——关联表很小，重建比对比 diff 更不容易出错 */
    private void saveCategories(Long accessoryId, Accessory accessory) {
        accessoryCategoryRepository.delete(new LambdaQueryWrapper<AccessoryCategory>()
                .eq(AccessoryCategory::getAccessoryId, accessoryId));
        if (Boolean.TRUE.equals(accessory.getFitAll())
                || accessory.getCategoryIds() == null || accessory.getCategoryIds().isEmpty()) {
            return;
        }
        // 去重，避免前端重复提交同一个机型撞上唯一索引
        for (Long categoryId : new LinkedHashSet<>(accessory.getCategoryIds())) {
            if (categoryId == null) continue;
            AccessoryCategory link = new AccessoryCategory();
            link.setAccessoryId(accessoryId);
            link.setCategoryId(categoryId);
            accessoryCategoryRepository.insert(link);
        }
    }

    /** 批量补适配机型的 ID 与名称，避免逐条查库 */
    private void fillCategories(List<Accessory> list) {
        if (list == null || list.isEmpty()) {
            return;
        }
        List<Long> ids = list.stream().map(Accessory::getId).filter(Objects::nonNull).collect(Collectors.toList());
        if (ids.isEmpty()) {
            return;
        }
        List<AccessoryCategory> links = accessoryCategoryRepository.selectList(
                new LambdaQueryWrapper<AccessoryCategory>().in(AccessoryCategory::getAccessoryId, ids));
        Map<Long, List<Long>> byAccessory = links.stream().collect(
                Collectors.groupingBy(AccessoryCategory::getAccessoryId,
                        Collectors.mapping(AccessoryCategory::getCategoryId, Collectors.toList())));

        Set<Long> categoryIds = links.stream().map(AccessoryCategory::getCategoryId).collect(Collectors.toSet());
        Map<Long, String> categoryNames = new HashMap<>();
        if (!categoryIds.isEmpty()) {
            for (Category category : categoryRepository.selectList(new LambdaQueryWrapper<Category>()
                    .eq(Category::getDeleteStatus, false)
                    .in(Category::getId, categoryIds))) {
                categoryNames.put(category.getId(), category.getName());
            }
        }
        for (Accessory item : list) {
            List<Long> own = byAccessory.getOrDefault(item.getId(), Collections.emptyList());
            item.setCategoryIds(own);
            item.setCategoryNames(own.stream()
                    .map(id -> categoryNames.getOrDefault(id, "已删除机型"))
                    .collect(Collectors.toList()));
        }
    }
}
