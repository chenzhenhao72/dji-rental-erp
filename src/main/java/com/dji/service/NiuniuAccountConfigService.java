package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.dji.common.dto.niuniu.NiuniuAccountConfigDTO;
import com.dji.common.vo.NiuniuAccountConfigVO;
import com.dji.common.vo.NiuniuMerchantOptionVO;
import com.dji.config.NiuniuProperties;
import com.dji.entity.DepositPlatform;
import com.dji.entity.DepositPlatformMerchant;
import com.dji.entity.NiuniuAccountConfig;
import com.dji.repository.DepositPlatformMerchantRepository;
import com.dji.repository.DepositPlatformRepository;
import com.dji.repository.NiuniuAccountConfigRepository;
import com.dji.repository.NiuniuQrCodeRequestRepository;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class NiuniuAccountConfigService {
    private final NiuniuAccountConfigRepository repository;
    private final DepositPlatformMerchantRepository merchantRepository;
    private final DepositPlatformRepository platformRepository;
    private final NiuniuQrCodeRequestRepository qrCodeRequestRepository;
    private final CredentialCipherService cipherService;
    private final NiuniuProperties legacyProperties;

    public List<NiuniuAccountConfigVO> list() {
        List<NiuniuAccountConfig> rows = repository.selectList(new LambdaQueryWrapper<NiuniuAccountConfig>()
                .eq(NiuniuAccountConfig::getDeleteStatus, false)
                .orderByDesc(NiuniuAccountConfig::getIsDefault).orderByDesc(NiuniuAccountConfig::getModifyTime));
        return rows.stream().map(this::toVO).collect(Collectors.toList());
    }

    /** 兼容旧控制台：读取当前默认账号。 */
    public NiuniuAccountConfigVO getConfig() {
        NiuniuAccountConfig current = current();
        if (current != null) return toVO(current);
        NiuniuAccountConfigVO result = new NiuniuAccountConfigVO();
        if (legacyProperties.isConfigured()) {
            result.setConfigured(true); result.setUsername(legacyProperties.getUsername());
            result.setPasswordConfigured(true); result.setSource("ENVIRONMENT"); result.setEnabled(true);
        } else result.setSource("DATABASE");
        return result;
    }

    public boolean isConfigured() { return !enabledAccounts().isEmpty() || legacyProperties.isConfigured(); }
    /**
     * Multi-account columns were introduced after the original single-account
     * table existed.  A pre-migration row can therefore have enabled=NULL.
     * Treat only an explicit false as disabled so the live dashboard and the
     * connection tester agree while the normalization migration catches up.
     */
    public List<NiuniuAccountConfig> enabledAccounts() {
        return repository.selectList(new LambdaQueryWrapper<NiuniuAccountConfig>()
                .eq(NiuniuAccountConfig::getDeleteStatus, false)
                .and(w -> w.eq(NiuniuAccountConfig::getEnabled, true)
                        .or().isNull(NiuniuAccountConfig::getEnabled))
                .orderByDesc(NiuniuAccountConfig::getIsDefault).orderByDesc(NiuniuAccountConfig::getModifyTime));
    }
    public NiuniuAccountConfig requireEnabled(Long accountId) {
        NiuniuAccountConfig account = accountId == null ? current() : repository.selectById(accountId);
        if (account == null || Boolean.TRUE.equals(account.getDeleteStatus()) || Boolean.FALSE.equals(account.getEnabled()))
            throw new IllegalStateException("牛牛账号不存在、已停用或尚未配置");
        if (!StringUtils.hasText(account.getPasswordCiphertext())) throw new IllegalStateException("牛牛账号密码尚未配置");
        return account;
    }
    public NiuniuAccountConfig findEnabledByMerchantId(Long merchantId) {
        if (merchantId == null) return null;
        return repository.selectOne(new LambdaQueryWrapper<NiuniuAccountConfig>()
                .eq(NiuniuAccountConfig::getDeleteStatus, false)
                .eq(NiuniuAccountConfig::getEnabled, true)
                .eq(NiuniuAccountConfig::getDepositPlatformMerchantId, merchantId).last("LIMIT 1"));
    }
    /** 同一运营商户归属用户下的可用牛牛账号；调用方必须仅在唯一时自动选择。 */
    public List<NiuniuAccountConfig> findEnabledByOwnerUserId(Long ownerUserId) {
        if (ownerUserId == null) return Collections.emptyList();
        return enabledAccounts().stream().filter(account -> {
            DepositPlatformMerchant merchant = account.getDepositPlatformMerchantId() == null ? null
                    : merchantRepository.selectById(account.getDepositPlatformMerchantId());
            return merchant != null && !Boolean.TRUE.equals(merchant.getDeleteStatus())
                    && Objects.equals(ownerUserId, merchant.getOwnerUserId());
        }).collect(Collectors.toList());
    }
    public String merchantName(NiuniuAccountConfig account) {
        if (account == null || account.getDepositPlatformMerchantId() == null) return null;
        DepositPlatformMerchant merchant = merchantRepository.selectById(account.getDepositPlatformMerchantId());
        return merchant == null || Boolean.TRUE.equals(merchant.getDeleteStatus()) ? null : merchant.getName();
    }
    public NiuniuAccountConfig requireDefault() {
        NiuniuAccountConfig account = current();
        if (account == null) throw new IllegalStateException("尚未设置默认牛牛账号");
        return requireEnabled(account.getId());
    }
    public Credentials requireCredentials(Long accountId) {
        NiuniuAccountConfig account = requireEnabled(accountId);
        return new Credentials(account.getId(), account.getUsername(), cipherService.decrypt(account.getPasswordCiphertext()));
    }
    /** 旧入口仅在数据库无账号时回退环境变量。 */
    public Credentials requireCredentials() {
        NiuniuAccountConfig account = current();
        if (account != null) return requireCredentials(account.getId());
        if (legacyProperties.isConfigured()) return new Credentials(null, legacyProperties.getUsername(), legacyProperties.getPassword());
        throw new IllegalStateException("牛牛免押账号尚未配置，请在账号管理中新增账号");
    }

    public Credentials credentialsForTest(NiuniuAccountConfigDTO dto) {
        String username = dto.getUsername().trim();
        if (StringUtils.hasText(dto.getPassword())) return new Credentials(dto.getId(), username, dto.getPassword());
        NiuniuAccountConfig account = dto.getId() == null ? current() : repository.selectById(dto.getId());
        if (account == null || !username.equals(account.getUsername())) throw new IllegalArgumentException("修改账号时请同时填写密码");
        return new Credentials(account.getId(), username, cipherService.decrypt(account.getPasswordCiphertext()));
    }

    @Transactional
    public NiuniuAccountConfigVO create(NiuniuAccountConfigDTO dto) { return saveAccount(dto, null); }
    @Transactional
    public NiuniuAccountConfigVO update(Long id, NiuniuAccountConfigDTO dto) { return saveAccount(dto, id); }
    @Transactional
    public NiuniuAccountConfigVO save(NiuniuAccountConfigDTO dto) {
        NiuniuAccountConfig existing = current();
        if (existing == null) {
            // 旧 /config 客户端没有商户字段：仅在唯一的全局默认牛牛商户存在时兼容。
            if (dto.getDepositPlatformMerchantId() == null) dto.setDepositPlatformMerchantId(resolveDefaultNiuniuMerchantId());
            dto.setEnabled(true); dto.setIsDefault(true);
            return saveAccount(dto, null);
        }
        dto.setDepositPlatformMerchantId(existing.getDepositPlatformMerchantId());
        dto.setEnabled(existing.getEnabled()); dto.setIsDefault(existing.getIsDefault());
        return saveAccount(dto, existing.getId());
    }
    private NiuniuAccountConfigVO saveAccount(NiuniuAccountConfigDTO dto, Long id) {
        if (!StringUtils.hasText(dto.getUsername())) throw new IllegalArgumentException("牛牛账号不能为空");
        if (dto.getDepositPlatformMerchantId() == null) throw new IllegalArgumentException("请选择牛牛免押商户");
        NiuniuAccountConfig existing = id == null ? null : repository.selectById(id);
        if (id != null && (existing == null || Boolean.TRUE.equals(existing.getDeleteStatus()))) throw new IllegalArgumentException("牛牛账号不存在");
        DepositPlatformMerchant merchant = requireNiuniuMerchant(dto.getDepositPlatformMerchantId());
        String username = dto.getUsername().trim();
        if (existing != null && !StringUtils.hasText(dto.getPassword()) && !username.equals(existing.getUsername())) {
            throw new IllegalArgumentException("修改牛牛账号名称时必须同时填写密码");
        }
        if (existing != null && (!username.equals(existing.getUsername())
                || !java.util.Objects.equals(dto.getDepositPlatformMerchantId(), existing.getDepositPlatformMerchantId()))
                && repository.countBusinessReferences(existing.getId()) > 0) {
            throw new IllegalArgumentException("该牛牛账号已有订单、二维码或租赁引用，不能修改登录名或绑定商户");
        }
        checkUnique(username, merchant.getId(), id);
        String ciphertext = existing == null ? null : existing.getPasswordCiphertext();
        if (StringUtils.hasText(dto.getPassword())) ciphertext = cipherService.encrypt(dto.getPassword());
        if (!StringUtils.hasText(ciphertext)) throw new IllegalArgumentException("首次配置或修改账号时必须填写密码");
        boolean enabled = dto.getEnabled() == null || dto.getEnabled();
        boolean defaultRequested = Boolean.TRUE.equals(dto.getIsDefault()) || (existing == null && enabledAccounts().isEmpty());
        boolean isDefault = defaultRequested || (existing != null && Boolean.TRUE.equals(existing.getIsDefault()));
        if (isDefault && !enabled) throw new IllegalArgumentException("默认牛牛账号必须启用");
        if (existing == null) { existing = new NiuniuAccountConfig(); existing.setDeleteStatus(false); }
        existing.setUsername(username); existing.setPasswordCiphertext(ciphertext); existing.setDepositPlatformMerchantId(merchant.getId());
        existing.setEnabled(enabled); existing.setIsDefault(isDefault);
        if (Boolean.TRUE.equals(existing.getIsDefault())) clearDefault(id);
        if (id == null) { existing.setTokenVersion(0L); repository.insert(existing); }
        else { existing.setTokenVersion((existing.getTokenVersion() == null ? 0L : existing.getTokenVersion()) + 1L); repository.updateById(existing); }
        return toVO(existing);
    }
    @Transactional
    public void setEnabled(Long id, boolean enabled) {
        NiuniuAccountConfig account = requireExisting(id);
        if (!enabled && Boolean.TRUE.equals(account.getIsDefault())) throw new IllegalArgumentException("默认牛牛账号不能停用，请先设置其他默认账号");
        account.setEnabled(enabled); account.setTokenVersion((account.getTokenVersion() == null ? 0L : account.getTokenVersion()) + 1L); repository.updateById(account);
    }
    @Transactional
    public void setDefault(Long id) {
        NiuniuAccountConfig account = requireEnabled(id);
        clearDefault(id); account.setIsDefault(true); repository.updateById(account);
    }
    @Transactional
    public void delete(Long id) {
        NiuniuAccountConfig account = requireExisting(id);
        if (Boolean.TRUE.equals(account.getIsDefault())) throw new IllegalArgumentException("默认牛牛账号不能删除，请先设置其他默认账号");
        if (repository.countBusinessReferences(id) > 0) throw new IllegalArgumentException("该牛牛账号已有订单、二维码或租赁引用，不能删除");
        if (qrCodeRequestRepository.countPendingByAccountId(id) > 0) throw new IllegalArgumentException("该牛牛账号存在待确认免押码请求，请先处理后再删除");
        account.setTokenVersion((account.getTokenVersion() == null ? 0L : account.getTokenVersion()) + 1L);
        repository.updateById(account);
        repository.deleteById(id);
    }
    @Transactional
    public NiuniuAccountConfigVO clear() {
        if (list().size() > 1) throw new IllegalStateException("存在多个牛牛账号，请在账号管理中指定删除账号");
        NiuniuAccountConfig current = current();
        if (current != null && repository.countBusinessReferences(current.getId()) > 0)
            throw new IllegalArgumentException("该牛牛账号已有订单、二维码或租赁引用，不能删除");
        if (current != null) repository.deleteById(current.getId());
        return getConfig();
    }
    public List<NiuniuMerchantOptionVO> merchantOptions(Long editingAccountId) {
        Set<Long> occupied = repository.selectList(new LambdaQueryWrapper<NiuniuAccountConfig>()
                .eq(NiuniuAccountConfig::getDeleteStatus, false)
                .ne(editingAccountId != null, NiuniuAccountConfig::getId, editingAccountId))
                .stream().map(NiuniuAccountConfig::getDepositPlatformMerchantId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, DepositPlatform> platforms = platformRepository.findAll().stream().collect(Collectors.toMap(DepositPlatform::getId, x -> x));
        return merchantRepository.selectList(new LambdaQueryWrapper<DepositPlatformMerchant>().eq(DepositPlatformMerchant::getDeleteStatus, false)).stream()
                .filter(m -> { DepositPlatform p = platforms.get(m.getDepositPlatformId()); return p != null && "NIUNIU".equalsIgnoreCase(p.getCode()); })
                .map(m -> { NiuniuMerchantOptionVO vo = new NiuniuMerchantOptionVO(); DepositPlatform p=platforms.get(m.getDepositPlatformId()); vo.setDepositPlatformId(p.getId()); vo.setDepositPlatformName(p.getName()); vo.setDepositPlatformMerchantId(m.getId()); vo.setDepositPlatformMerchantName(m.getName()); vo.setOccupied(occupied.contains(m.getId())); return vo; }).collect(Collectors.toList());
    }
    public void recordSync(Long id, boolean success, String error) {
        repository.update(null, new LambdaUpdateWrapper<NiuniuAccountConfig>().eq(NiuniuAccountConfig::getId,id)
                .set(NiuniuAccountConfig::getLastSyncTime, LocalDateTime.now()).set(NiuniuAccountConfig::getLastSyncStatus, success ? "SUCCESS" : "FAILED")
                .set(NiuniuAccountConfig::getLastSyncError, success ? null : limit(error, 500)));
    }
    private NiuniuAccountConfig current() {
        return repository.selectOne(new LambdaQueryWrapper<NiuniuAccountConfig>()
                .eq(NiuniuAccountConfig::getDeleteStatus, false)
                .and(w -> w.eq(NiuniuAccountConfig::getEnabled, true)
                        .or().isNull(NiuniuAccountConfig::getEnabled))
                .orderByDesc(NiuniuAccountConfig::getIsDefault)
                .orderByDesc(NiuniuAccountConfig::getModifyTime)
                .last("LIMIT 1"));
    }
    private NiuniuAccountConfig requireExisting(Long id) { NiuniuAccountConfig a=repository.selectById(id); if(a==null||Boolean.TRUE.equals(a.getDeleteStatus())) throw new IllegalArgumentException("牛牛账号不存在"); return a; }
    private void clearDefault(Long keepId) {
        // A newly-created first account has no row to preserve; the explicit
        // mapper statements also remain safe when an account is promoted to
        // default while other accounts already exist.
        if (keepId == null) repository.clearAllDefaults();
        else repository.clearOtherDefaults(keepId);
    }
    private void checkUnique(String username, Long merchantId, Long exclude) { List<NiuniuAccountConfig> rows=repository.selectList(new LambdaQueryWrapper<NiuniuAccountConfig>().eq(NiuniuAccountConfig::getDeleteStatus,false)); for(NiuniuAccountConfig r:rows) if(!Objects.equals(r.getId(),exclude) && (username.equals(r.getUsername())||Objects.equals(merchantId,r.getDepositPlatformMerchantId()))) throw new IllegalArgumentException(username.equals(r.getUsername())?"牛牛登录账号已被使用":"该牛牛免押商户已绑定其他账号"); }
    private DepositPlatformMerchant requireNiuniuMerchant(Long id) { DepositPlatformMerchant m=merchantRepository.selectById(id); if(m==null||Boolean.TRUE.equals(m.getDeleteStatus())) throw new IllegalArgumentException("免押商户不存在或已停用"); DepositPlatform p=platformRepository.selectById(m.getDepositPlatformId()); if(p==null||Boolean.TRUE.equals(p.getDeleteStatus())||!"NIUNIU".equalsIgnoreCase(p.getCode())) throw new IllegalArgumentException("请选择牛牛免押平台下的商户"); return m; }
    private Long resolveDefaultNiuniuMerchantId() {
        Map<Long, DepositPlatform> platforms = platformRepository.findAll().stream()
                .collect(Collectors.toMap(DepositPlatform::getId, x -> x));
        List<DepositPlatformMerchant> defaults = merchantRepository.selectList(new LambdaQueryWrapper<DepositPlatformMerchant>()
                        .eq(DepositPlatformMerchant::getDeleteStatus, false)
                        .eq(DepositPlatformMerchant::getIsDefault, true)).stream()
                .filter(m -> { DepositPlatform p = platforms.get(m.getDepositPlatformId()); return p != null && !Boolean.TRUE.equals(p.getDeleteStatus()) && "NIUNIU".equalsIgnoreCase(p.getCode()); })
                .collect(Collectors.toList());
        if (defaults.size() != 1) throw new IllegalArgumentException("旧版配置兼容需要恰好一个有效默认牛牛免押商户，请到账号管理选择商户");
        return defaults.get(0).getId();
    }
    private NiuniuAccountConfigVO toVO(NiuniuAccountConfig a) { NiuniuAccountConfigVO v=new NiuniuAccountConfigVO(); v.setId(a.getId());v.setUsername(a.getUsername());v.setConfigured(StringUtils.hasText(a.getPasswordCiphertext()));v.setPasswordConfigured(v.isConfigured());v.setSource("DATABASE");v.setEnabled(!Boolean.FALSE.equals(a.getEnabled()));v.setDefault(Boolean.TRUE.equals(a.getIsDefault()));v.setDepositPlatformMerchantId(a.getDepositPlatformMerchantId());v.setLastSyncTime(a.getLastSyncTime());v.setLastSyncStatus(a.getLastSyncStatus());v.setLastSyncError(a.getLastSyncError());v.setModifyTime(a.getModifyTime()); DepositPlatformMerchant m=a.getDepositPlatformMerchantId()==null?null:merchantRepository.selectById(a.getDepositPlatformMerchantId()); if(m!=null){v.setDepositPlatformMerchantName(m.getName());v.setDepositPlatformId(m.getDepositPlatformId());DepositPlatform p=platformRepository.selectById(m.getDepositPlatformId());if(p!=null)v.setDepositPlatformName(p.getName());} return v; }
    private String limit(String value,int n){return value==null?null:value.length()<=n?value:value.substring(0,n);}
    @Getter public static final class Credentials {
        private final Long accountId;
        private final String username;
        private final String password;
        /** Legacy tests and environment-only clients have no account identifier. */
        public Credentials(String username, String password) { this(null, username, password); }
        public Credentials(Long id, String username, String password) { this.accountId=id;this.username=username;this.password=password; }
    }
}
