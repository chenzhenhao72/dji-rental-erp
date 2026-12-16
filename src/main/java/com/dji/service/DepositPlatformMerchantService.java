package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.dji.common.dto.DepositPlatformMerchantDTO;
import com.dji.entity.DepositPlatform;
import com.dji.entity.DepositPlatformMerchant;
import com.dji.entity.User;
import com.dji.repository.DepositPlatformMerchantRepository;
import com.dji.repository.DepositPlatformRepository;
import com.dji.repository.UserRepository;
import com.dji.repository.NiuniuAccountConfigRepository;
import com.dji.entity.NiuniuAccountConfig;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class DepositPlatformMerchantService {
    private final DepositPlatformMerchantRepository repository;
    private final DepositPlatformRepository platformRepository;
    private final UserRepository userRepository;
    private final NiuniuAccountConfigRepository niuniuAccountRepository;

    public List<DepositPlatformMerchant> list() {
        List<DepositPlatformMerchant> rows = repository.selectList(new LambdaQueryWrapper<DepositPlatformMerchant>()
                .eq(DepositPlatformMerchant::getDeleteStatus, false)
                .orderByDesc(DepositPlatformMerchant::getIsDefault)
                .orderByAsc(DepositPlatformMerchant::getDepositPlatformId)
                .orderByAsc(DepositPlatformMerchant::getCreateTime));
        attachOwnerNames(rows);
        return rows;
    }

    public List<DepositPlatformMerchant> listByPlatformId(Long platformId) {
        List<DepositPlatformMerchant> rows = repository.selectList(new LambdaQueryWrapper<DepositPlatformMerchant>()
                .eq(DepositPlatformMerchant::getDepositPlatformId, platformId)
                .eq(DepositPlatformMerchant::getDeleteStatus, false)
                .orderByDesc(DepositPlatformMerchant::getIsDefault)
                .orderByAsc(DepositPlatformMerchant::getCreateTime));
        attachOwnerNames(rows);
        return rows;
    }

    public DepositPlatformMerchant getById(Long id) {
        DepositPlatformMerchant merchant = id == null ? null : repository.selectById(id);
        if (merchant == null || Boolean.TRUE.equals(merchant.getDeleteStatus())) return null;
        attachOwnerNames(new ArrayList<DepositPlatformMerchant>(java.util.Collections.singletonList(merchant)));
        return merchant;
    }

    public DepositPlatformMerchant findDefault() {
        DepositPlatformMerchant merchant = repository.findDefault();
        if (merchant != null) attachOwnerNames(new ArrayList<DepositPlatformMerchant>(java.util.Collections.singletonList(merchant)));
        return merchant;
    }

    public DepositPlatformMerchant resolve(Long platformId, Long merchantId) {
        if (merchantId != null) {
            DepositPlatformMerchant merchant = getById(merchantId);
            if (merchant == null) throw new IllegalArgumentException("免押商户不存在或已停用，请重新选择");
            if (platformId != null && !platformId.equals(merchant.getDepositPlatformId())) {
                throw new IllegalArgumentException("免押商户不属于所选平台，请重新选择");
            }
            return merchant;
        }
        if (platformId == null) {
            DepositPlatformMerchant merchant = findDefault();
            if (merchant == null) throw new IllegalStateException("未设置默认免押商户");
            return merchant;
        }
        List<DepositPlatformMerchant> rows = listByPlatformId(platformId);
        if (rows.size() != 1) throw new IllegalArgumentException("该免押平台包含多个商户，请选择商户");
        return rows.get(0);
    }

    @Transactional
    public void add(Long platformId, DepositPlatformMerchantDTO dto) {
        dto.setDepositPlatformId(platformId);
        validate(dto, null);
        if (Boolean.TRUE.equals(dto.getIsDefault())) clearDefault();
        repository.insert(fromDto(dto));
    }

    @Transactional
    public void update(DepositPlatformMerchantDTO dto) {
        if (dto == null || dto.getId() == null) throw new IllegalArgumentException("商户ID不能为空");
        DepositPlatformMerchant current = getById(dto.getId());
        if (current == null) throw new IllegalArgumentException("免押商户不存在或已停用");
        if (dto.getDepositPlatformId() == null) dto.setDepositPlatformId(current.getDepositPlatformId());
        if (Boolean.TRUE.equals(current.getIsDefault()) && !Boolean.TRUE.equals(dto.getIsDefault())) {
            throw new IllegalArgumentException("默认免押商户不能直接取消，请设置另一个默认商户");
        }
        validate(dto, dto.getId());
        if (Boolean.TRUE.equals(dto.getIsDefault())) clearDefault();
        DepositPlatformMerchant entity = fromDto(dto);
        entity.setId(dto.getId());
        repository.updateById(entity);
    }

    @Transactional
    public void setDefault(Long id) {
        DepositPlatformMerchant merchant = getById(id);
        if (merchant == null) throw new IllegalArgumentException("免押商户不存在或已停用");
        validateOwner(merchant.getOwnerUserId());
        clearDefault();
        repository.update(null, new LambdaUpdateWrapper<DepositPlatformMerchant>()
                .eq(DepositPlatformMerchant::getId, id)
                .set(DepositPlatformMerchant::getIsDefault, true));
    }

    @Transactional
    public void delete(Long id) {
        DepositPlatformMerchant merchant = getById(id);
        if (merchant == null) return;
        if (Boolean.TRUE.equals(merchant.getIsDefault())) throw new IllegalArgumentException("默认免押商户不能删除，请先设置其他默认商户");
        NiuniuAccountConfig account = niuniuAccountRepository.selectOne(new LambdaQueryWrapper<NiuniuAccountConfig>()
                .eq(NiuniuAccountConfig::getDeleteStatus, false)
                .eq(NiuniuAccountConfig::getDepositPlatformMerchantId, id).last("LIMIT 1"));
        if (account != null) throw new IllegalArgumentException("该免押商户已绑定牛牛账号「" + account.getUsername() + "」，请先停用或删除账号");
        repository.deleteById(id);
    }

    public long countByPlatformId(Long platformId) {
        return repository.selectCount(new LambdaQueryWrapper<DepositPlatformMerchant>()
                .eq(DepositPlatformMerchant::getDepositPlatformId, platformId)
                .eq(DepositPlatformMerchant::getDeleteStatus, false));
    }

    private void clearDefault() {
        repository.update(null, new LambdaUpdateWrapper<DepositPlatformMerchant>()
                .eq(DepositPlatformMerchant::getDeleteStatus, false)
                .eq(DepositPlatformMerchant::getIsDefault, true)
                .set(DepositPlatformMerchant::getIsDefault, false));
    }

    private void validate(DepositPlatformMerchantDTO dto, Long excludeId) {
        if (dto == null || dto.getDepositPlatformId() == null) throw new IllegalArgumentException("所属免押平台不能为空");
        DepositPlatform platform = platformRepository.selectById(dto.getDepositPlatformId());
        if (platform == null || Boolean.TRUE.equals(platform.getDeleteStatus())) throw new IllegalArgumentException("所属免押平台不存在或已停用");
        if (!StringUtils.hasText(dto.getName())) throw new IllegalArgumentException("商户名称不能为空");
        if (dto.getFeeRate() == null || dto.getFeeRate().compareTo(BigDecimal.ZERO) < 0 || dto.getFeeRate().compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalArgumentException("手续费率必须在0到1之间");
        }
        validateOwner(dto.getOwnerUserId());
        LambdaQueryWrapper<DepositPlatformMerchant> duplicate = new LambdaQueryWrapper<DepositPlatformMerchant>()
                .eq(DepositPlatformMerchant::getDepositPlatformId, dto.getDepositPlatformId())
                .eq(DepositPlatformMerchant::getName, dto.getName().trim())
                .eq(DepositPlatformMerchant::getDeleteStatus, false);
        if (excludeId != null) duplicate.ne(DepositPlatformMerchant::getId, excludeId);
        if (repository.selectCount(duplicate) > 0) throw new IllegalArgumentException("同一平台下商户名称不能重复");
    }

    private void validateOwner(Long ownerUserId) {
        User user = ownerUserId == null ? null : userRepository.findById(ownerUserId);
        if (user == null || !Boolean.TRUE.equals(user.getStatus())) throw new IllegalArgumentException("商户归属用户不存在或已停用");
    }

    private DepositPlatformMerchant fromDto(DepositPlatformMerchantDTO dto) {
        DepositPlatformMerchant entity = new DepositPlatformMerchant();
        entity.setDepositPlatformId(dto.getDepositPlatformId());
        entity.setName(dto.getName().trim());
        entity.setFeeRate(dto.getFeeRate());
        entity.setRemark(dto.getRemark());
        entity.setOwnerUserId(dto.getOwnerUserId());
        entity.setIsDefault(Boolean.TRUE.equals(dto.getIsDefault()));
        return entity;
    }

    private void attachOwnerNames(List<DepositPlatformMerchant> rows) {
        List<Long> ids = rows.stream().map(DepositPlatformMerchant::getOwnerUserId).filter(java.util.Objects::nonNull).distinct().collect(Collectors.toList());
        if (ids.isEmpty()) return;
        Map<Long, String> names = new HashMap<>();
        for (User user : userRepository.selectBatchIds(ids)) {
            names.put(user.getId(), StringUtils.hasText(user.getName()) ? user.getName() : user.getUsername());
        }
        for (DepositPlatformMerchant row : rows) row.setOwnerUserName(names.get(row.getOwnerUserId()));
    }
}
