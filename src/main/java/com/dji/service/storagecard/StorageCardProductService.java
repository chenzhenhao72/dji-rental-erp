package com.dji.service.storagecard;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.dji.common.PageVO;
import com.dji.common.dto.storagecard.StorageCardProductQueryDTO;
import com.dji.common.dto.storagecard.StorageCardProductSaveDTO;
import com.dji.common.vo.storagecard.StorageCardOptionsVO;
import com.dji.common.vo.storagecard.StorageCardProductVO;
import com.dji.entity.StorageCardProduct;
import com.dji.repository.StorageCardProductRepository;
import com.dji.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class StorageCardProductService {
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private final StorageCardProductRepository productRepository;

    public List<StorageCardOptionsVO.ProductOption> options() {
        List<StorageCardProduct> list = productRepository.selectList(new LambdaQueryWrapper<StorageCardProduct>()
                .eq(StorageCardProduct::getDeleteStatus, false)
                .eq(StorageCardProduct::getStatus, true)
                .orderByAsc(StorageCardProduct::getSort)
                .orderByAsc(StorageCardProduct::getId));
        return list.stream().map(p -> {
            StorageCardOptionsVO.ProductOption opt = new StorageCardOptionsVO.ProductOption();
            opt.setId(String.valueOf(p.getId()));
            opt.setProductName(p.getProductName());
            opt.setSpecification(p.getSpecification());
            opt.setSuggestedPrice(p.getSuggestedPrice() == null ? BigDecimal.ZERO : p.getSuggestedPrice());
            return opt;
        }).collect(Collectors.toList());
    }

    public PageVO<StorageCardProductVO> page(StorageCardProductQueryDTO query) {
        long current = query.getCurrent() == null || query.getCurrent() < 1 ? 1L : query.getCurrent();
        long size = query.getSize() == null || query.getSize() < 1 ? 20L : Math.min(100L, query.getSize());
        LambdaQueryWrapper<StorageCardProduct> wrapper = new LambdaQueryWrapper<StorageCardProduct>()
                .eq(StorageCardProduct::getDeleteStatus, false)
                .orderByAsc(StorageCardProduct::getSort)
                .orderByDesc(StorageCardProduct::getId);
        if (query.getStatus() != null) wrapper.eq(StorageCardProduct::getStatus, query.getStatus());
        if (StringUtils.hasText(query.getKeyword())) {
            String kw = query.getKeyword().trim();
            wrapper.and(w -> w.like(StorageCardProduct::getProductName, kw).or().like(StorageCardProduct::getSpecification, kw));
        }
        Page<StorageCardProduct> page = productRepository.selectPage(new Page<>(current, size), wrapper);
        boolean isAdmin = SecurityUtils.isAdmin();
        List<StorageCardProductVO> records = page.getRecords().stream()
                .map(p -> toVO(p, isAdmin))
                .collect(Collectors.toList());
        return PageVO.of(records, page.getTotal(), page.getCurrent(), page.getSize());
    }

    @Transactional
    public StorageCardProductVO create(StorageCardProductSaveDTO dto) {
        StorageCardProduct p = new StorageCardProduct();
        p.setProductName(dto.getProductName().trim());
        p.setSpecification(dto.getSpecification().trim());
        p.setSuggestedPrice(dto.getSuggestedPrice() == null ? BigDecimal.ZERO : dto.getSuggestedPrice());
        if (SecurityUtils.isAdmin()) {
            p.setDefaultCost(dto.getDefaultCost());
        }
        p.setSort(dto.getSort() == null ? 0 : dto.getSort());
        p.setStatus(dto.getStatus() == null || dto.getStatus());
        p.setRemark(dto.getRemark() == null ? null : dto.getRemark().trim());
        p.setDeleteStatus(false);
        productRepository.insert(p);
        return toVO(p, SecurityUtils.isAdmin());
    }

    @Transactional
    public StorageCardProductVO update(Long id, StorageCardProductSaveDTO dto) {
        StorageCardProduct p = productRepository.selectById(id);
        if (p == null || Boolean.TRUE.equals(p.getDeleteStatus())) {
            throw new IllegalArgumentException("商品规格记录不存在或已被删除");
        }
        p.setProductName(dto.getProductName().trim());
        p.setSpecification(dto.getSpecification().trim());
        p.setSuggestedPrice(dto.getSuggestedPrice() == null ? BigDecimal.ZERO : dto.getSuggestedPrice());
        if (SecurityUtils.isAdmin()) {
            p.setDefaultCost(dto.getDefaultCost());
        }
        p.setSort(dto.getSort() == null ? 0 : dto.getSort());
        if (dto.getStatus() != null) p.setStatus(dto.getStatus());
        p.setRemark(dto.getRemark() == null ? null : dto.getRemark().trim());
        productRepository.updateById(p);
        return toVO(p, SecurityUtils.isAdmin());
    }

    @Transactional
    public void delete(Long id) {
        StorageCardProduct p = productRepository.selectById(id);
        if (p != null && !Boolean.TRUE.equals(p.getDeleteStatus())) {
            p.setDeleteStatus(true);
            productRepository.updateById(p);
        }
    }

    private StorageCardProductVO toVO(StorageCardProduct p, boolean isAdmin) {
        StorageCardProductVO vo = new StorageCardProductVO();
        vo.setId(String.valueOf(p.getId()));
        vo.setProductName(p.getProductName());
        vo.setSpecification(p.getSpecification());
        vo.setSuggestedPrice(p.getSuggestedPrice());
        if (isAdmin) {
            vo.setDefaultCost(p.getDefaultCost());
        } else {
            vo.setDefaultCost(null);
        }
        vo.setSort(p.getSort());
        vo.setStatus(p.getStatus());
        vo.setRemark(p.getRemark());
        if (p.getCreateTime() != null) vo.setCreateTime(p.getCreateTime().format(FMT));
        if (p.getModifyTime() != null) vo.setModifyTime(p.getModifyTime().format(FMT));
        return vo;
    }
}
