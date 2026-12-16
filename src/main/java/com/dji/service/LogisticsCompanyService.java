package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.dji.common.PageDTO;
import com.dji.common.PageVO;
import com.dji.common.dto.LogisticsCompanyDTO;
import com.dji.entity.LogisticsCompany;
import com.dji.repository.LogisticsCompanyRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 物流公司服务
 * <p>管理 logistics_company 表的增删改查和分页查询。</p>
 */
@Service
@RequiredArgsConstructor
public class LogisticsCompanyService {

    private static final String UNUSED_COMPANY_CODE = "JD";

    private final LogisticsCompanyRepository logisticsCompanyRepository;

    /** 分页查询，支持按名称/编码模糊搜索 */
    public PageVO<LogisticsCompany> page(PageDTO dto) {
        Page<LogisticsCompany> page = new Page<>(dto.getCurrent(), dto.getSize());
        LambdaQueryWrapper<LogisticsCompany> wrapper = new LambdaQueryWrapper<>();
        if (dto.getKeyword() != null && !dto.getKeyword().isEmpty()) {
            wrapper.and(w -> w.like(LogisticsCompany::getName, dto.getKeyword())
                    .or().like(LogisticsCompany::getCode, dto.getKeyword()));
        }
        wrapper.eq(LogisticsCompany::getDeleteStatus, false)
                .ne(LogisticsCompany::getCode, UNUSED_COMPANY_CODE);
        wrapper.orderByAsc(LogisticsCompany::getSort);
        Page<LogisticsCompany> result = logisticsCompanyRepository.selectPage(page, wrapper);
        return PageVO.of(result);
    }

    /** 查询全部可用物流公司列表 */
    public List<LogisticsCompany> list() {
        LambdaQueryWrapper<LogisticsCompany> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(LogisticsCompany::getDeleteStatus, false)
                .ne(LogisticsCompany::getCode, UNUSED_COMPANY_CODE);
        wrapper.orderByAsc(LogisticsCompany::getSort);
        return logisticsCompanyRepository.selectList(wrapper);
    }

    /** 按 ID 查询单个物流公司 */
    public LogisticsCompany getById(Long id) {
        return logisticsCompanyRepository.findById(id);
    }

    /** 新增（DTO 版本） */
    @Transactional
    public void add(LogisticsCompanyDTO dto) {
        LogisticsCompany entity = new LogisticsCompany();
        entity.setName(dto.getName());
        entity.setCode(dto.getCode());
        entity.setContact(dto.getContact());
        entity.setMobile(dto.getMobile());
        entity.setAddress(dto.getAddress());
        entity.setDescription(dto.getDescription());
        entity.setSfPhoneSuffixes(normalizeSfPhoneSuffixes(dto.getCode(), dto.getSfPhoneSuffixes()));
        entity.setSort(dto.getSort());
        entity.setStatus(dto.getStatus());
        add(entity);
    }

    /** 更新（DTO 版本） */
    @Transactional
    public void update(LogisticsCompanyDTO dto) {
        LogisticsCompany entity = new LogisticsCompany();
        entity.setId(dto.getId());
        entity.setName(dto.getName());
        entity.setCode(dto.getCode());
        entity.setContact(dto.getContact());
        entity.setMobile(dto.getMobile());
        entity.setAddress(dto.getAddress());
        entity.setDescription(dto.getDescription());
        entity.setSfPhoneSuffixes(normalizeSfPhoneSuffixes(dto.getCode(), dto.getSfPhoneSuffixes()));
        entity.setSort(dto.getSort());
        entity.setStatus(dto.getStatus());
        update(entity);
    }

    /** 新增物流公司，编码不可重复 */
    @Transactional
    public void add(LogisticsCompany entity) {
        LogisticsCompany exist = logisticsCompanyRepository.findByCode(entity.getCode());
        if (exist != null) {
            throw new IllegalArgumentException("物流公司编码已存在");
        }
        logisticsCompanyRepository.insert(entity);
    }

    /** 更新物流公司，编码不可与其他物流公司冲突 */
    @Transactional
    public void update(LogisticsCompany entity) {
        LogisticsCompany exist = logisticsCompanyRepository.findById(entity.getId());
        if (exist == null) {
            throw new IllegalArgumentException("物流公司不存在");
        }
        LambdaQueryWrapper<LogisticsCompany> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(LogisticsCompany::getCode, entity.getCode())
                .ne(LogisticsCompany::getId, entity.getId())
                .eq(LogisticsCompany::getDeleteStatus, false);
        if (logisticsCompanyRepository.selectCount(wrapper) > 0) {
            throw new IllegalArgumentException("物流公司编码已存在");
        }
        logisticsCompanyRepository.updateById(entity);
    }

    /** 软删除物流公司 */
    @Transactional
    public void delete(Long id) {
        if (logisticsCompanyRepository.selectById(id) == null) {
            throw new IllegalArgumentException("物流公司不存在");
        }
        logisticsCompanyRepository.deleteById(id);
    }

    /** 启用/禁用物流公司 */
    @Transactional
    public void toggleStatus(Long id, Boolean status) {
        LogisticsCompany exist = logisticsCompanyRepository.findById(id);
        if (exist == null) {
            throw new IllegalArgumentException("物流公司不存在");
        }
        exist.setStatus(status);
        logisticsCompanyRepository.updateById(exist);
    }

    static String normalizeSfPhoneSuffixes(String code, String value) {
        if (code == null || !"SF".equalsIgnoreCase(code.trim())) return null;
        if (value == null || value.trim().isEmpty()) return SfExpressService.DEFAULT_PHONE_STRATEGY;
        String[] parts = value.trim().split("[,，;；\\s]+");
        Set<String> normalized = new LinkedHashSet<>();
        for (String part : parts) {
            if (part == null || part.trim().isEmpty()) continue;
            String token = part.trim().toUpperCase(Locale.ROOT);
            if (!"CUSTOMER".equals(token) && !token.matches("\\d{4}")) {
                throw new IllegalArgumentException("顺丰查询尾号只支持4位数字或 CUSTOMER");
            }
            normalized.add(token);
        }
        if (normalized.isEmpty()) throw new IllegalArgumentException("顺丰查询尾号不能为空");
        if (normalized.size() > 20) throw new IllegalArgumentException("顺丰查询尾号最多配置20项");
        return String.join(",", normalized);
    }
}
