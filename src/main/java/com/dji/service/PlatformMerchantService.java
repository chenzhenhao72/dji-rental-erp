package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.dji.common.dto.PlatformMerchantDTO;
import com.dji.common.vo.SourceAccountMerchantOptionVO;
import com.dji.entity.Platform;
import com.dji.entity.PlatformMerchant;
import com.dji.entity.User;
import com.dji.repository.PlatformMerchantRepository;
import com.dji.repository.PlatformRepository;
import com.dji.repository.UserRepository;
import com.dji.repository.XianyuSellerAccountRepository;
import com.dji.repository.XianguanjiaAccountRepository;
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
public class PlatformMerchantService {
    private final PlatformMerchantRepository repository;
    private final PlatformRepository platformRepository;
    private final UserRepository userRepository;
    private final XianyuSellerAccountRepository xianyuSellerAccountRepository;
    private final XianguanjiaAccountRepository xianguanjiaAccountRepository;

    public List<PlatformMerchant> list() {
        List<PlatformMerchant> rows = repository.selectList(new LambdaQueryWrapper<PlatformMerchant>()
                .eq(PlatformMerchant::getDeleteStatus, false)
                .orderByDesc(PlatformMerchant::getIsDefault)
                .orderByAsc(PlatformMerchant::getPlatformId)
                .orderByAsc(PlatformMerchant::getCreateTime));
        attachOwnerNames(rows);
        return rows;
    }

    public List<PlatformMerchant> listByPlatformId(Long platformId) {
        List<PlatformMerchant> rows = repository.selectList(new LambdaQueryWrapper<PlatformMerchant>()
                .eq(PlatformMerchant::getPlatformId, platformId)
                .eq(PlatformMerchant::getDeleteStatus, false)
                .orderByDesc(PlatformMerchant::getIsDefault)
                .orderByAsc(PlatformMerchant::getCreateTime));
        attachOwnerNames(rows);
        return rows;
    }

    public PlatformMerchant getById(Long id) {
        PlatformMerchant merchant = id == null ? null : repository.selectById(id);
        if (merchant == null || Boolean.TRUE.equals(merchant.getDeleteStatus())) return null;
        attachOwnerNames(new ArrayList<PlatformMerchant>(java.util.Collections.singletonList(merchant)));
        return merchant;
    }

    /** 查询当前归属用户名下的有效运营商户；订单筛选以实时商户归属为准。 */
    public List<Long> findIdsByOwnerUserIds(List<Long> ownerUserIds) {
        if (ownerUserIds == null || ownerUserIds.isEmpty()) return java.util.Collections.emptyList();
        return repository.selectList(new LambdaQueryWrapper<PlatformMerchant>()
                        .select(PlatformMerchant::getId)
                        .in(PlatformMerchant::getOwnerUserId, ownerUserIds)
                        .eq(PlatformMerchant::getDeleteStatus, false))
                .stream().map(PlatformMerchant::getId)
                .filter(java.util.Objects::nonNull)
                .distinct().collect(Collectors.toList());
    }

    /**
     * 由卖家 Cookie 身份检测回写店铺头像。
     *
     * <p>头像属于运营商户而非某一次 Cookie 会话，因此卖家订单和闲管家店铺
     * 两个来源页面可稳定复用；上游未返回头像时保留已有值。</p>
     */
    public void refreshShopAvatar(Long merchantId, String shopAvatarUrl) {
        if (merchantId == null || !StringUtils.hasText(shopAvatarUrl)) {
            return;
        }
        String normalized = shopAvatarUrl.trim();
        if (normalized.length() > 500) {
            throw new IllegalArgumentException("店铺头像地址长度异常");
        }
        repository.update(null, new LambdaUpdateWrapper<PlatformMerchant>()
                .eq(PlatformMerchant::getId, merchantId)
                .eq(PlatformMerchant::getDeleteStatus, false)
                .set(PlatformMerchant::getShopAvatarUrl, normalized));
    }

    /** 来源账号绑定使用：商户必须有效，且同类型账号只能占用一次。 */
    public PlatformMerchant requireAssignableToSellerAccount(Long merchantId, Long currentAccountId) {
        return requireAssignableToSource(merchantId, currentAccountId, true);
    }

    /** 来源账号绑定使用：商户必须有效，且同类型账号只能占用一次。 */
    public PlatformMerchant requireAssignableToXianguanjiaAccount(Long merchantId, Long currentAccountId) {
        return requireAssignableToSource(merchantId, currentAccountId, false);
    }

    public List<SourceAccountMerchantOptionVO> sellerAccountOptions(Long currentAccountId) {
        return sourceAccountOptions(currentAccountId, true);
    }

    public List<SourceAccountMerchantOptionVO> xianguanjiaAccountOptions(Long currentAccountId) {
        return sourceAccountOptions(currentAccountId, false);
    }

    public PlatformMerchant findDefault() {
        PlatformMerchant merchant = repository.findDefault();
        if (merchant != null) attachOwnerNames(new ArrayList<PlatformMerchant>(java.util.Collections.singletonList(merchant)));
        return merchant;
    }

    /** 兼容旧客户端：父平台只有一个有效商户时才能自动解析。 */
    public PlatformMerchant resolve(Long platformId, Long merchantId) {
        if (merchantId != null) {
            PlatformMerchant merchant = getById(merchantId);
            if (merchant == null) throw new IllegalArgumentException("运营商户不存在或已停用，请重新选择");
            if (platformId != null && !platformId.equals(merchant.getPlatformId())) {
                throw new IllegalArgumentException("运营商户不属于所选平台，请重新选择");
            }
            return merchant;
        }
        if (platformId == null) {
            PlatformMerchant merchant = findDefault();
            if (merchant == null) throw new IllegalStateException("未设置默认运营商户");
            return merchant;
        }
        List<PlatformMerchant> rows = listByPlatformId(platformId);
        if (rows.size() != 1) throw new IllegalArgumentException("该运营平台包含多个商户，请选择商户");
        return rows.get(0);
    }

    @Transactional
    public void add(Long platformId, PlatformMerchantDTO dto) {
        dto.setPlatformId(platformId);
        validate(dto, null);
        if (Boolean.TRUE.equals(dto.getIsDefault())) clearDefault();
        PlatformMerchant entity = fromDto(dto);
        repository.insert(entity);
    }

    @Transactional
    public void update(PlatformMerchantDTO dto) {
        if (dto == null || dto.getId() == null) throw new IllegalArgumentException("商户ID不能为空");
        PlatformMerchant current = getById(dto.getId());
        if (current == null) throw new IllegalArgumentException("运营商户不存在或已停用");
        if (dto.getPlatformId() == null) dto.setPlatformId(current.getPlatformId());
        if (Boolean.TRUE.equals(current.getIsDefault()) && !Boolean.TRUE.equals(dto.getIsDefault())) {
            throw new IllegalArgumentException("默认运营商户不能直接取消，请设置另一个默认商户");
        }
        validate(dto, dto.getId());
        if (Boolean.TRUE.equals(dto.getIsDefault())) clearDefault();
        PlatformMerchant entity = fromDto(dto);
        entity.setId(dto.getId());
        repository.updateById(entity);
        if (!entity.getName().equals(current.getName())) {
            xianyuSellerAccountRepository.update(null, new LambdaUpdateWrapper<com.dji.entity.XianyuSellerAccount>()
                    .eq(com.dji.entity.XianyuSellerAccount::getPlatformMerchantId, entity.getId())
                    .set(com.dji.entity.XianyuSellerAccount::getName, entity.getName()));
            xianguanjiaAccountRepository.update(null, new LambdaUpdateWrapper<com.dji.entity.XianguanjiaAccount>()
                    .eq(com.dji.entity.XianguanjiaAccount::getPlatformMerchantId, entity.getId())
                    .set(com.dji.entity.XianguanjiaAccount::getName, entity.getName()));
        }
    }

    @Transactional
    public void setDefault(Long id) {
        PlatformMerchant merchant = getById(id);
        if (merchant == null) throw new IllegalArgumentException("运营商户不存在或已停用");
        validateOwner(merchant.getOwnerUserId());
        clearDefault();
        repository.update(null, new LambdaUpdateWrapper<PlatformMerchant>()
                .eq(PlatformMerchant::getId, id)
                .set(PlatformMerchant::getIsDefault, true));
    }

    @Transactional
    public void delete(Long id) {
        PlatformMerchant merchant = id == null ? null : repository.findByIdForUpdate(id);
        if (merchant == null) return;
        if (Boolean.TRUE.equals(merchant.getIsDefault())) {
            throw new IllegalArgumentException("默认运营商户不能删除，请先设置其他默认商户");
        }
        List<String> bindings = sourceAccountBindingNames(id);
        if (!bindings.isEmpty()) {
            throw new IllegalArgumentException("运营商户已关联来源店铺，需先删除或停用：" + String.join("、", bindings));
        }
        repository.deleteById(id);
    }

    public long countByPlatformId(Long platformId) {
        return repository.selectCount(new LambdaQueryWrapper<PlatformMerchant>()
                .eq(PlatformMerchant::getPlatformId, platformId)
                .eq(PlatformMerchant::getDeleteStatus, false));
    }

    public List<String> sourceAccountBindingNamesByPlatform(Long platformId) {
        List<String> names = new ArrayList<>();
        for (PlatformMerchant merchant : listByPlatformId(platformId)) {
            names.addAll(sourceAccountBindingNames(merchant.getId()));
        }
        return names;
    }

    private void clearDefault() {
        repository.update(null, new LambdaUpdateWrapper<PlatformMerchant>()
                .eq(PlatformMerchant::getDeleteStatus, false)
                .eq(PlatformMerchant::getIsDefault, true)
                .set(PlatformMerchant::getIsDefault, false));
    }

    private void validate(PlatformMerchantDTO dto, Long excludeId) {
        if (dto == null || dto.getPlatformId() == null) throw new IllegalArgumentException("所属运营平台不能为空");
        Platform platform = platformRepository.selectById(dto.getPlatformId());
        if (platform == null || Boolean.TRUE.equals(platform.getDeleteStatus())) throw new IllegalArgumentException("所属运营平台不存在或已停用");
        if (!StringUtils.hasText(dto.getName())) throw new IllegalArgumentException("商户名称不能为空");
        if (dto.getFeeRate() == null || dto.getFeeRate().compareTo(BigDecimal.ZERO) < 0 || dto.getFeeRate().compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalArgumentException("手续费率必须在0到1之间");
        }
        validateOwner(dto.getOwnerUserId());
        LambdaQueryWrapper<PlatformMerchant> duplicate = new LambdaQueryWrapper<PlatformMerchant>()
                .eq(PlatformMerchant::getPlatformId, dto.getPlatformId())
                .eq(PlatformMerchant::getName, dto.getName().trim())
                .eq(PlatformMerchant::getDeleteStatus, false);
        if (excludeId != null) duplicate.ne(PlatformMerchant::getId, excludeId);
        if (repository.selectCount(duplicate) > 0) throw new IllegalArgumentException("同一平台下商户名称不能重复");
    }

    private void validateOwner(Long ownerUserId) {
        User user = ownerUserId == null ? null : userRepository.findById(ownerUserId);
        if (user == null || !Boolean.TRUE.equals(user.getStatus())) throw new IllegalArgumentException("商户归属用户不存在或已停用");
    }

    private PlatformMerchant requireAssignableToSource(Long merchantId, Long currentAccountId, boolean sellerSource) {
        PlatformMerchant merchant = merchantId == null ? null : repository.findByIdForUpdate(merchantId);
        if (merchant == null) throw new IllegalArgumentException("运营商户不存在或已停用，请重新选择");
        long occupied = sellerSource
                ? xianyuSellerAccountRepository.selectCount(new LambdaQueryWrapper<com.dji.entity.XianyuSellerAccount>()
                        .eq(com.dji.entity.XianyuSellerAccount::getPlatformMerchantId, merchantId)
                        .eq(com.dji.entity.XianyuSellerAccount::getEnabled, true)
                        .eq(com.dji.entity.XianyuSellerAccount::getDeleteStatus, false)
                        .ne(currentAccountId != null, com.dji.entity.XianyuSellerAccount::getId, currentAccountId))
                : xianguanjiaAccountRepository.selectCount(new LambdaQueryWrapper<com.dji.entity.XianguanjiaAccount>()
                        .eq(com.dji.entity.XianguanjiaAccount::getPlatformMerchantId, merchantId)
                        .eq(com.dji.entity.XianguanjiaAccount::getEnabled, true)
                        .eq(com.dji.entity.XianguanjiaAccount::getDeleteStatus, false)
                        .ne(currentAccountId != null, com.dji.entity.XianguanjiaAccount::getId, currentAccountId));
        if (occupied > 0) {
            throw new IllegalArgumentException("该运营商户已绑定" + (sellerSource ? "卖家账号" : "闲管家店铺") + "，请先解除原绑定");
        }
        return merchant;
    }

    private List<SourceAccountMerchantOptionVO> sourceAccountOptions(Long currentAccountId, boolean sellerSource) {
        List<Platform> platforms = platformRepository.selectList(new LambdaQueryWrapper<Platform>()
                .eq(Platform::getDeleteStatus, false)
                .orderByAsc(Platform::getSortOrder).orderByAsc(Platform::getId));
        Map<Long, Long> occupied = new HashMap<>();
        if (sellerSource) {
            for (com.dji.entity.XianyuSellerAccount account : xianyuSellerAccountRepository.selectList(
                    new LambdaQueryWrapper<com.dji.entity.XianyuSellerAccount>()
                            .isNotNull(com.dji.entity.XianyuSellerAccount::getPlatformMerchantId)
                            .eq(com.dji.entity.XianyuSellerAccount::getEnabled, true)
                            .eq(com.dji.entity.XianyuSellerAccount::getDeleteStatus, false))) {
                occupied.put(account.getPlatformMerchantId(), account.getId());
            }
        } else {
            for (com.dji.entity.XianguanjiaAccount account : xianguanjiaAccountRepository.selectList(
                    new LambdaQueryWrapper<com.dji.entity.XianguanjiaAccount>()
                            .isNotNull(com.dji.entity.XianguanjiaAccount::getPlatformMerchantId)
                            .eq(com.dji.entity.XianguanjiaAccount::getEnabled, true)
                            .eq(com.dji.entity.XianguanjiaAccount::getDeleteStatus, false))) {
                occupied.put(account.getPlatformMerchantId(), account.getId());
            }
        }
        List<SourceAccountMerchantOptionVO> result = new ArrayList<>();
        for (Platform platform : platforms) {
            for (PlatformMerchant merchant : listByPlatformId(platform.getId())) {
                SourceAccountMerchantOptionVO option = new SourceAccountMerchantOptionVO();
                option.setPlatformId(platform.getId());
                option.setPlatformName(platform.getName());
                option.setPlatformMerchantId(merchant.getId());
                option.setPlatformMerchantName(merchant.getName());
                Long owner = occupied.get(merchant.getId());
                // currentAccountId is an account ID rather than a merchant ID; preserve its own selected merchant.
                option.setOccupied(owner != null && !owner.equals(currentAccountId));
                result.add(option);
            }
        }
        return result;
    }

    private List<String> sourceAccountBindingNames(Long merchantId) {
        List<String> names = new ArrayList<>();
        for (com.dji.entity.XianyuSellerAccount account : xianyuSellerAccountRepository.selectList(
                new LambdaQueryWrapper<com.dji.entity.XianyuSellerAccount>()
                        .eq(com.dji.entity.XianyuSellerAccount::getPlatformMerchantId, merchantId)
                        .eq(com.dji.entity.XianyuSellerAccount::getEnabled, true)
                        .eq(com.dji.entity.XianyuSellerAccount::getDeleteStatus, false))) {
            names.add("卖家账号[" + account.getName() + "]");
        }
        for (com.dji.entity.XianguanjiaAccount account : xianguanjiaAccountRepository.selectList(
                new LambdaQueryWrapper<com.dji.entity.XianguanjiaAccount>()
                        .eq(com.dji.entity.XianguanjiaAccount::getPlatformMerchantId, merchantId)
                        .eq(com.dji.entity.XianguanjiaAccount::getEnabled, true)
                        .eq(com.dji.entity.XianguanjiaAccount::getDeleteStatus, false))) {
            names.add("闲管家店铺[" + account.getName() + "]");
        }
        return names;
    }

    private PlatformMerchant fromDto(PlatformMerchantDTO dto) {
        PlatformMerchant entity = new PlatformMerchant();
        entity.setPlatformId(dto.getPlatformId());
        entity.setName(dto.getName().trim());
        entity.setFeeRate(dto.getFeeRate());
        entity.setRemark(dto.getRemark());
        entity.setOwnerUserId(dto.getOwnerUserId());
        entity.setIsDefault(Boolean.TRUE.equals(dto.getIsDefault()));
        return entity;
    }

    private void attachOwnerNames(List<PlatformMerchant> rows) {
        List<Long> ids = rows.stream().map(PlatformMerchant::getOwnerUserId).filter(java.util.Objects::nonNull).distinct().collect(Collectors.toList());
        if (ids.isEmpty()) return;
        Map<Long, String> names = new HashMap<>();
        for (User user : userRepository.selectBatchIds(ids)) {
            names.put(user.getId(), StringUtils.hasText(user.getName()) ? user.getName() : user.getUsername());
        }
        for (PlatformMerchant row : rows) row.setOwnerUserName(names.get(row.getOwnerUserId()));
    }
}
