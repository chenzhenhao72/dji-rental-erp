package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.dji.common.vo.XianguanjiaAccountVO;
import com.dji.entity.Platform;
import com.dji.entity.PlatformMerchant;
import com.dji.entity.XianguanjiaAccount;
import com.dji.repository.PlatformRepository;
import com.dji.repository.XianguanjiaAccountRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 闲管家店铺账号管理（多店铺，AppKey/AppSecret 落库前用 {@link CredentialCipherService} 加密）。
 *
 * <p>与 {@link XianyuSellerAccountService}（Cookie 抓取版）是并列的两套账号体系，
 * 互不共享数据表、互不影响启停。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class XianguanjiaAccountService {

    private final XianguanjiaAccountRepository accountRepository;
    private final CredentialCipherService credentialCipherService;
    private final PlatformMerchantService platformMerchantService;
    private final PlatformRepository platformRepository;

    public List<XianguanjiaAccountVO> list() {
        List<XianguanjiaAccount> accounts = accountRepository.selectList(
                new LambdaQueryWrapper<XianguanjiaAccount>().orderByAsc(XianguanjiaAccount::getId));
        List<XianguanjiaAccountVO> out = new ArrayList<>();
        for (XianguanjiaAccount a : accounts) {
            out.add(toVO(a));
        }
        return out;
    }

    public XianguanjiaAccount requireById(Long id) {
        XianguanjiaAccount account = accountRepository.selectById(id);
        if (account == null) {
            throw new IllegalArgumentException("闲管家店铺不存在（id=" + id + "）");
        }
        return account;
    }

    /** 供 API 客户端/同步任务使用：取解密后的凭据。未配置凭据时返回 null。 */
    public XianguanjiaApiClient.Credential resolveCredential(XianguanjiaAccount account) {
        if (!StringUtils.hasText(account.getAppKeyCiphertext()) || !StringUtils.hasText(account.getAppSecretCiphertext())) {
            return null;
        }
        String appKey = credentialCipherService.decrypt(account.getAppKeyCiphertext());
        String appSecret = credentialCipherService.decrypt(account.getAppSecretCiphertext());
        return new XianguanjiaApiClient.Credential(appKey, appSecret, account.getMerchantId());
    }

    /** @deprecated 来源店铺必须通过运营商户创建，禁止自由名称入口。 */
    @Deprecated
    public XianguanjiaAccountVO create(String name, String merchantId, Boolean enabled, Boolean syncEnabled,
                                        Boolean autoSyncRentalEnabled) {
        throw new UnsupportedOperationException("闲管家店铺必须选择运营商户创建");
    }

    /** 新版入口：店铺展示名称完全由运营商户派生。 */
    @Transactional
    public XianguanjiaAccountVO createWithMerchant(Long platformMerchantId, String merchantId, Boolean enabled,
                                                    Boolean syncEnabled, Boolean autoSyncRentalEnabled) {
        PlatformMerchant merchant = platformMerchantService.requireAssignableToXianguanjiaAccount(platformMerchantId, null);
        XianguanjiaAccount account = new XianguanjiaAccount();
        account.setPlatformMerchantId(merchant.getId());
        account.setName(merchant.getName());
        account.setMerchantId(StringUtils.hasText(merchantId) ? merchantId.trim() : null);
        account.setEnabled(enabled == null || enabled);
        account.setSyncEnabled(syncEnabled != null && syncEnabled);
        account.setAutoSyncRentalEnabled(false);
        accountRepository.insert(account);
        return toVO(account);
    }

    /** @deprecated 来源店铺必须通过运营商户更新，禁止自由名称入口。 */
    @Deprecated
    public XianguanjiaAccountVO update(Long id, String name, String merchantId, Boolean enabled, Boolean syncEnabled,
                                        Boolean autoSyncRentalEnabled) {
        throw new UnsupportedOperationException("闲管家店铺必须通过运营商户更新");
    }

    /** 新版入口：店铺改绑后仅影响后续转租赁订单，历史订单快照保持不动。 */
    @Transactional
    public XianguanjiaAccountVO updateWithMerchant(final Long id, final Long platformMerchantId, final String merchantId, final Boolean enabled,
                                                    final Boolean syncEnabled, final Boolean autoSyncRentalEnabled) {
        return SourceAccountLockManager.shared().withXianguanjiaLock(id, new java.util.function.Supplier<XianguanjiaAccountVO>() {
            @Override public XianguanjiaAccountVO get() {
                return updateWithMerchantLocked(id, platformMerchantId, merchantId, enabled, syncEnabled, autoSyncRentalEnabled);
            }
        });
    }

    private XianguanjiaAccountVO updateWithMerchantLocked(Long id, Long platformMerchantId, String merchantId, Boolean enabled,
                                                           Boolean syncEnabled, Boolean autoSyncRentalEnabled) {
        XianguanjiaAccount account = requireById(id);
        PlatformMerchant merchant;
        if (platformMerchantId == null) {
            merchant = platformMerchantService.getById(account.getPlatformMerchantId());
            if (merchant == null) {
                throw new IllegalStateException("闲管家店铺未关联有效运营商户，无法更新");
            }
        } else {
            merchant = platformMerchantService.requireAssignableToXianguanjiaAccount(platformMerchantId, id);
        }
        account.setPlatformMerchantId(merchant.getId());
        account.setName(merchant.getName());
        // 编辑开关时未提交 merchantId 必须保持原值；只有显式传空字符串才清空商务商家 ID。
        boolean clearMerchantId = merchantId != null && !StringUtils.hasText(merchantId);
        if (merchantId != null) {
            account.setMerchantId(clearMerchantId ? null : merchantId.trim());
        }
        if (enabled != null) account.setEnabled(enabled);
        if (syncEnabled != null) account.setSyncEnabled(syncEnabled);
        account.setAutoSyncRentalEnabled(false);
        if (Boolean.FALSE.equals(account.getEnabled())) account.setSyncEnabled(false);
        accountRepository.updateById(account);
        if (clearMerchantId) {
            accountRepository.update(null, new LambdaUpdateWrapper<XianguanjiaAccount>()
                    .eq(XianguanjiaAccount::getId, id).set(XianguanjiaAccount::getMerchantId, null));
        }
        return toVO(account);
    }

    public List<com.dji.common.vo.SourceAccountMerchantOptionVO> merchantOptions(Long currentAccountId) {
        return platformMerchantService.xianguanjiaAccountOptions(currentAccountId);
    }

    @Transactional
    public void updateCredential(Long id, String appKey, String appSecret) {
        requireById(id);
        if (!StringUtils.hasText(appKey) || !StringUtils.hasText(appSecret)) {
            throw new IllegalArgumentException("AppKey / AppSecret 不能为空");
        }
        XianguanjiaAccount update = new XianguanjiaAccount();
        update.setId(id);
        update.setAppKeyCiphertext(credentialCipherService.encrypt(appKey.trim()));
        update.setAppSecretCiphertext(credentialCipherService.encrypt(appSecret.trim()));
        int affected = accountRepository.updateById(update);
        if (affected != 1) {
            throw new IllegalStateException("店铺凭据数据库更新未生效");
        }
    }

    public void delete(Long id) {
        requireById(id);
        accountRepository.deleteById(id);
    }

    public List<XianguanjiaAccount> listEnabledSyncAccounts() {
        return accountRepository.selectList(new LambdaQueryWrapper<XianguanjiaAccount>()
                .eq(XianguanjiaAccount::getEnabled, true)
                .eq(XianguanjiaAccount::getSyncEnabled, true));
    }

    /** 手动批量同步用：只看是否停用，不受"定时同步"开关限制（跟闲鱼卖家账号同名方法口径一致）。 */
    public List<XianguanjiaAccount> listEnabledAccounts() {
        return accountRepository.selectList(new LambdaQueryWrapper<XianguanjiaAccount>()
                .eq(XianguanjiaAccount::getEnabled, true)
                .orderByAsc(XianguanjiaAccount::getId));
    }

    public void recordSyncResult(Long id, boolean success, String message) {
        try {
            XianguanjiaAccount update = new XianguanjiaAccount();
            update.setId(id);
            update.setLastSyncTime(LocalDateTime.now());
            update.setLastSyncSuccess(success);
            update.setLastSyncMessage(message != null && message.length() > 500
                    ? message.substring(0, 500) : message);
            accountRepository.updateById(update);
        } catch (Exception e) {
            log.warn("记录闲管家店铺[{}]同步结果失败: {}", id, e.getMessage());
        }
    }

    private XianguanjiaAccountVO toVO(XianguanjiaAccount a) {
        XianguanjiaAccountVO vo = new XianguanjiaAccountVO();
        vo.setId(a.getId());
        vo.setPlatformMerchantId(a.getPlatformMerchantId());
        PlatformMerchant merchant = a.getPlatformMerchantId() == null || platformMerchantService == null
                ? null : platformMerchantService.getById(a.getPlatformMerchantId());
        Platform parent = merchant == null || platformRepository == null ? null : platformRepository.selectById(merchant.getPlatformId());
        vo.setPlatformMerchantName(merchant != null ? merchant.getName() : a.getName());
        vo.setPlatformId(parent != null ? parent.getId() : null);
        vo.setPlatformName(parent != null ? parent.getName() : null);
        vo.setShopAvatarUrl(merchant != null ? merchant.getShopAvatarUrl() : null);
        vo.setName(vo.getPlatformMerchantName());
        vo.setMerchantId(a.getMerchantId());
        vo.setCredentialConfigured(StringUtils.hasText(a.getAppKeyCiphertext())
                && StringUtils.hasText(a.getAppSecretCiphertext()));
        vo.setEnabled(a.getEnabled());
        vo.setSyncEnabled(a.getSyncEnabled());
        vo.setAutoSyncRentalEnabled(Boolean.TRUE.equals(a.getAutoSyncRentalEnabled()));
        vo.setLastSyncTime(a.getLastSyncTime());
        vo.setLastSyncSuccess(a.getLastSyncSuccess());
        vo.setLastSyncMessage(a.getLastSyncMessage());
        return vo;
    }
}
