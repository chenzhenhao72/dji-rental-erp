package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.dji.common.vo.XianyuSellerAccountVO;
import com.dji.config.XianyuSellerProperties;
import com.dji.entity.XianyuSellerAccount;
import com.dji.entity.XianyuSellerOrder;
import com.dji.entity.Platform;
import com.dji.entity.PlatformMerchant;
import com.dji.repository.PlatformRepository;
import com.dji.repository.XianyuSellerAccountRepository;
import com.dji.repository.XianyuSellerOrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import javax.annotation.PostConstruct;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 闲鱼卖家账号管理（支持多账号/多店铺同步）。
 *
 * <p>账号必须显式绑定运营商户，应用启动不会再创建自由命名的默认账号。
 * 已存在的旧版“默认账号”只用于回填它已有的历史卖家订单快照，不会影响租赁订单结算快照。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class XianyuSellerAccountService {

    private static final String DEFAULT_ACCOUNT_NAME = "默认账号";

    private final XianyuSellerAccountRepository accountRepository;
    private final XianyuSellerOrderRepository sellerOrderRepository;
    private final XianyuSellerMtopClient mtopClient;
    private final XianyuSellerOrderService sellerOrderService;
    private final PlatformMerchantService platformMerchantService;
    private final PlatformRepository platformRepository;
    private final XianyuSellerProperties properties;
    private final Map<Long, ReentrantLock> syncLocks = new ConcurrentHashMap<>();

    @PostConstruct
    public void ensureDefaultAccount() {
        try {
            long count = accountRepository.selectCount(null);
            if (count == 0) {
                log.info("闲鱼卖家账号表为空，等待在运营商户下手动绑定账号；不再创建无商户归属的默认账号");
            }
            backfillLegacyOrders();
            backfillSessionIdentityHashes();
        } catch (Exception e) {
            // 账号自动迁移失败不应阻断应用启动；用户仍可通过接口手动新建账号
            log.warn("闲鱼卖家账号自动迁移失败: {}", e.getMessage());
        }
    }

    /**
     * 为账号补会话指纹，供诊断使用。
     *
     * <p>cookie2 是浏览器会话字段，不是卖家主体 ID；不同账号可能复用该字段，
     * 因此不能据此自动停用账号或拒绝保存 Cookie。实际订单归属仍由同步时的
     * order_id 冲突保护决定。</p>
     */
    private void backfillSessionIdentityHashes() {
        List<XianyuSellerAccount> accounts = accountRepository.selectList(
                new LambdaQueryWrapper<XianyuSellerAccount>().orderByAsc(XianyuSellerAccount::getId));
        for (XianyuSellerAccount account : accounts) {
            XianyuSellerAccount update = new XianyuSellerAccount();
            update.setId(account.getId());
            if (!Boolean.TRUE.equals(account.getEnabled())) {
                update.setSessionIdentityHash(null);
                accountRepository.update(null, new LambdaUpdateWrapper<XianyuSellerAccount>()
                        .eq(XianyuSellerAccount::getId, account.getId())
                        .set(XianyuSellerAccount::getSessionIdentityHash, null));
                mtopClient.evictAccountSession(account.getId());
                continue;
            }
            if (!StringUtils.hasText(account.getCookie())) {
                continue;
            }
            try {
                update.setSessionIdentityHash(XianyuSellerMtopClient.sessionIdentityHash(account.getCookie()));
                accountRepository.updateById(update);
            } catch (IllegalArgumentException e) {
                log.warn("闲鱼卖家账号[{}] Cookie 身份字段无效: {}", account.getName(), e.getMessage());
            }
        }
    }

    /** 把历史卖家订单快照（account_id 为空）回填为默认账号，避免多账号上线后旧数据"无主" */
    private void backfillLegacyOrders() {
        XianyuSellerAccount defaultAccount = accountRepository.selectOne(
                new LambdaQueryWrapper<XianyuSellerAccount>()
                        .eq(XianyuSellerAccount::getName, DEFAULT_ACCOUNT_NAME)
                        .orderByAsc(XianyuSellerAccount::getId)
                        .last("limit 1"));
        if (defaultAccount == null) {
            return;
        }
        Long unassigned = sellerOrderRepository.selectCount(
                new LambdaQueryWrapper<XianyuSellerOrder>().isNull(XianyuSellerOrder::getAccountId));
        if (unassigned == null || unassigned == 0) {
            return;
        }
        sellerOrderRepository.update(null, new LambdaUpdateWrapper<XianyuSellerOrder>()
                .isNull(XianyuSellerOrder::getAccountId)
                .set(XianyuSellerOrder::getAccountId, defaultAccount.getId())
                .set(XianyuSellerOrder::getAccountName, defaultAccount.getName()));
        log.info("已把 {} 条历史卖家订单快照回填归属账号[{}]", unassigned, defaultAccount.getName());
    }

    public List<XianyuSellerAccountVO> list() {
        List<XianyuSellerAccount> accounts = accountRepository.selectList(
                new LambdaQueryWrapper<XianyuSellerAccount>().orderByAsc(XianyuSellerAccount::getId));
        List<XianyuSellerAccountVO> out = new ArrayList<>();
        for (XianyuSellerAccount a : accounts) {
            out.add(toVO(a));
        }
        return out;
    }

    public List<com.dji.common.vo.SourceAccountMerchantOptionVO> sellerMerchantOptions(Long currentAccountId) {
        return platformMerchantService.sellerAccountOptions(currentAccountId);
    }

    public XianyuSellerAccount requireById(Long id) {
        XianyuSellerAccount account = accountRepository.selectById(id);
        if (account == null) {
            throw new IllegalArgumentException("账号不存在（id=" + id + "）");
        }
        return account;
    }

    /** @deprecated 来源账号必须通过运营商户创建，禁止自由名称入口。 */
    @Deprecated
    public XianyuSellerAccountVO create(String name, Boolean enabled, Boolean syncEnabled,
                                         Boolean autoSyncRentalEnabled) {
        throw new UnsupportedOperationException("卖家账号必须选择运营商户创建");
    }

    /** 新版入口：账号名称由运营商户派生，前端不再提交自由名称。 */
    @Transactional
    public XianyuSellerAccountVO createWithMerchant(Long platformMerchantId, Boolean enabled, Boolean syncEnabled,
                                                     Boolean autoSyncRentalEnabled) {
        PlatformMerchant merchant = platformMerchantService.requireAssignableToSellerAccount(platformMerchantId, null);
        XianyuSellerAccount account = new XianyuSellerAccount();
        account.setPlatformMerchantId(merchant.getId());
        account.setName(merchant.getName());
        account.setEnabled(enabled == null || enabled);
        account.setSessionStatus("UNKNOWN");
        account.setSyncEnabled(syncEnabled != null && syncEnabled);
        account.setAutoSyncRentalEnabled(false);
        accountRepository.insert(account);
        return toVO(account);
    }

    /** @deprecated 来源账号必须通过运营商户更新，禁止自由名称入口。 */
    @Deprecated
    public XianyuSellerAccountVO update(Long id, String name, Boolean enabled, Boolean syncEnabled,
                                         Boolean autoSyncRentalEnabled) {
        throw new UnsupportedOperationException("卖家账号必须通过运营商户更新");
    }

    /** 新版入口：可改绑定商户及同步开关，名称始终取商户档案。 */
    @Transactional
    public XianyuSellerAccountVO updateWithMerchant(final Long id, final Long platformMerchantId, final Boolean enabled,
                                                     final Boolean syncEnabled, final Boolean autoSyncRentalEnabled) {
        return SourceAccountLockManager.shared().withSellerLock(id, new java.util.function.Supplier<XianyuSellerAccountVO>() {
            @Override public XianyuSellerAccountVO get() {
                return updateWithMerchantLocked(id, platformMerchantId, enabled, syncEnabled, autoSyncRentalEnabled);
            }
        });
    }

    private XianyuSellerAccountVO updateWithMerchantLocked(Long id, Long platformMerchantId, Boolean enabled,
                                                           Boolean syncEnabled, Boolean autoSyncRentalEnabled) {
        XianyuSellerAccount account = requireById(id);
        PlatformMerchant merchant;
        if (platformMerchantId == null) {
            merchant = platformMerchantService.getById(account.getPlatformMerchantId());
            if (merchant == null) {
                throw new IllegalStateException("卖家账号未关联有效运营商户，无法更新");
            }
        } else {
            merchant = platformMerchantService.requireAssignableToSellerAccount(platformMerchantId, id);
        }
        String oldName = account.getName();
        account.setPlatformMerchantId(merchant.getId());
        account.setName(merchant.getName());
        if (enabled != null) account.setEnabled(enabled);
        if (syncEnabled != null) account.setSyncEnabled(syncEnabled);
        account.setAutoSyncRentalEnabled(false);
        if (Boolean.FALSE.equals(account.getEnabled())) {
            account.setSessionIdentityHash(null);
            account.setSyncEnabled(false);
        }
        accountRepository.updateById(account);
        if (Boolean.FALSE.equals(account.getEnabled())) {
            accountRepository.update(null, new LambdaUpdateWrapper<XianyuSellerAccount>()
                    .eq(XianyuSellerAccount::getId, id)
                    .set(XianyuSellerAccount::getSessionIdentityHash, null)
                    .set(XianyuSellerAccount::getSessionStatus, "UNKNOWN")
                    .set(XianyuSellerAccount::getSessionCheckedTime, null)
                    .set(XianyuSellerAccount::getSessionErrorCode, null)
                    .set(XianyuSellerAccount::getSyncEnabled, false));
            afterCommit(new Runnable() {
                @Override public void run() { mtopClient.evictAccountSession(id); }
            });
        }
        if (!account.getName().equals(oldName)) {
            sellerOrderRepository.update(null, new LambdaUpdateWrapper<XianyuSellerOrder>()
                    .eq(XianyuSellerOrder::getAccountId, id)
                    .set(XianyuSellerOrder::getAccountName, account.getName()));
        }
        return toVO(account);
    }

    @Transactional
    public void updateCookie(Long id, String cookie) {
        ReentrantLock lock = syncLocks.computeIfAbsent(id, key -> new ReentrantLock());
        lock.lock();
        try {
            updateCookieLocked(id, cookie);
        } finally {
            lock.unlock();
        }
    }

    /**
     * 接收 Agent 签名推送的 Cookie。先在隔离 Mtop 会话验证店铺身份，确认后才替换当前账号会话。
     */
    @Transactional
    public Map<String, Object> refreshCookieFromAgent(String sellerName, String agentAccountId, String cookie) {
        if (!StringUtils.hasText(sellerName) || sellerName.trim().length() > 128) {
            throw new IllegalArgumentException("卖家店铺名称无效");
        }
        if (!StringUtils.hasText(agentAccountId) || agentAccountId.trim().length() > 100) {
            throw new IllegalArgumentException("Agent 账号标识无效");
        }
        List<XianyuSellerAccount> accounts = accountRepository.selectList(
                new LambdaQueryWrapper<XianyuSellerAccount>()
                        .eq(XianyuSellerAccount::getName, sellerName.trim())
                        .eq(XianyuSellerAccount::getEnabled, true)
                        .eq(XianyuSellerAccount::getDeleteStatus, false));
        if (accounts == null || accounts.isEmpty()) {
            throw new IllegalArgumentException("未找到已启用的卖家账号");
        }
        if (accounts.size() != 1) {
            throw new IllegalArgumentException("卖家店铺名称对应多个账号，拒绝自动更新");
        }
        final XianyuSellerAccount account = accounts.get(0);
        if (account.getPlatformMerchantId() == null
                || platformMerchantService.getById(account.getPlatformMerchantId()) == null) {
            throw new IllegalArgumentException("卖家账号未绑定有效运营商户");
        }
        ReentrantLock lock = syncLocks.computeIfAbsent(account.getId(), key -> new ReentrantLock());
        lock.lock();
        try {
            XianyuSellerMtopClient.VerifiedSellerCookie verified = mtopClient.verifyAndRefreshSellerCookie(cookie);
            String observed = firstText(verified.getIdentity().get("displayName"),
                    verified.getIdentity().get("displayNick"));
            if (!sellerName.trim().equals(observed)) {
                throw new IllegalArgumentException("Cookie 店铺身份不匹配");
            }
            String refreshedCookie = verified.getCookie();
            boolean duplicate = refreshedCookie.equals(XianyuSellerMtopClient.sanitizeCookie(account.getCookie()));
            XianyuSellerAccount update = new XianyuSellerAccount();
            update.setId(account.getId());
            update.setCookie(refreshedCookie);
            update.setCookieUpdatedTime(LocalDateTime.now());
            update.setSessionIdentityHash(XianyuSellerMtopClient.sessionIdentityHash(refreshedCookie));
            update.setSessionStatus("VALID");
            update.setSessionCheckedTime(LocalDateTime.now());
            update.setSessionErrorCode(null);
            if (accountRepository.updateById(update) != 1) {
                throw new IllegalStateException("账号 Cookie 数据库更新未生效");
            }
            afterCommit(new Runnable() {
                @Override
                public void run() {
                    mtopClient.replaceAccountSession(account.getId(), refreshedCookie);
                }
            });
            refreshMerchantAvatar(account, verified.getIdentity());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("accountId", account.getId());
            out.put("updated", !duplicate);
            out.put("duplicate", duplicate);
            out.put("sessionStatus", "VALID");
            return out;
        } catch (java.io.IOException
                 | com.dji.exception.SellerSessionExpiredException
                 | com.dji.exception.SellerPermissionDeniedException e) {
            throw new IllegalArgumentException("Cookie 会话验证失败: " + safeMessage(e));
        } finally {
            lock.unlock();
        }
    }

    private static String firstText(Object first, Object second) {
        if (first != null && StringUtils.hasText(String.valueOf(first))) return String.valueOf(first).trim();
        if (second != null && StringUtils.hasText(String.valueOf(second))) return String.valueOf(second).trim();
        return null;
    }

    private void updateCookieLocked(Long id, String cookie) {
        XianyuSellerAccount account = requireById(id);
        String sanitized = XianyuSellerMtopClient.sanitizeCookie(cookie == null ? null : cookie.trim());
        if (!StringUtils.hasText(sanitized)) {
            throw new IllegalArgumentException("Cookie 不能为空");
        }
        if (sanitized.length() > 32768) {
            throw new IllegalArgumentException("Cookie 长度异常（超过 32768 字符）");
        }
        String identityHash = XianyuSellerMtopClient.sessionIdentityHash(sanitized);
        boolean enabled = Boolean.TRUE.equals(account.getEnabled());

        XianyuSellerAccount update = new XianyuSellerAccount();
        update.setId(id);
        update.setCookie(sanitized);
        update.setSessionIdentityHash(enabled ? identityHash : null);
        update.setCookieUpdatedTime(LocalDateTime.now());
        int affected = accountRepository.updateById(update);
        if (affected != 1) {
            throw new IllegalStateException("账号 Cookie 数据库更新未生效");
        }
        accountRepository.update(null, new LambdaUpdateWrapper<XianyuSellerAccount>()
                .eq(XianyuSellerAccount::getId, id)
                .set(XianyuSellerAccount::getSessionIdentityHash, enabled ? identityHash : null)
                .set(XianyuSellerAccount::getSessionStatus, "UNKNOWN")
                .set(XianyuSellerAccount::getSessionCheckedTime, null)
                .set(XianyuSellerAccount::getSessionErrorCode, null));
        // 数据库写入成功后才切换内存并执行轻量验证；验证失败不会回滚已保存的新 Cookie。
        afterCommit(new Runnable() {
            @Override
            public void run() {
                if (!enabled) {
                    mtopClient.evictAccountSession(id);
                    return;
                }
                mtopClient.replaceAccountSession(id, sanitized);
                try {
                    Map<String, Object> identity = mtopClient.verifyAccountSession(id);
                    refreshMerchantAvatar(account, identity);
                } catch (Exception e) {
                    log.info("闲鱼卖家账号[{}]新 Cookie 轻量验证未通过，状态已记录: {}", id, safeMessage(e));
                }
            }
        });
    }

    @Transactional
    public void delete(Long id) {
        requireById(id);
        accountRepository.update(null, new LambdaUpdateWrapper<XianyuSellerAccount>()
                .eq(XianyuSellerAccount::getId, id)
                .set(XianyuSellerAccount::getSessionIdentityHash, null));
        accountRepository.deleteById(id);
        afterCommit(new Runnable() {
            @Override
            public void run() {
                mtopClient.evictAccountSession(id);
                syncLocks.remove(id);
            }
        });
    }

    /** 手动/定时触发单个账号同步 */
    public java.util.Map<String, Object> sync(Long id) {
        ReentrantLock lock = syncLocks.computeIfAbsent(id, key -> new ReentrantLock());
        lock.lock();
        try {
            XianyuSellerAccount account = requireById(id);
            validateStoredIdentity(account);
            java.util.Map<String, Object> result = sellerOrderService.syncSoldOrders(account);
            boolean success = Boolean.TRUE.equals(result.get("success"));
            recordSyncResult(id, success, summarize(result));
            return result;
        } catch (RuntimeException e) {
            recordSyncResult(id, false, safeMessage(e));
            throw e;
        } finally {
            lock.unlock();
        }
    }

    /** 同步一笔指定订单；与整账号同步及 Cookie 心跳共用账号锁，但不改整批同步台账。 */
    public Map<String, Object> syncOrder(Long id, String orderId) {
        ReentrantLock lock = syncLocks.computeIfAbsent(id, key -> new ReentrantLock());
        lock.lock();
        try {
            XianyuSellerAccount account = requireById(id);
            if (!Boolean.TRUE.equals(account.getEnabled())) {
                throw new IllegalArgumentException("账号[" + account.getName() + "]已停用");
            }
            validateStoredIdentity(account);
            return sellerOrderService.syncSoldOrder(account, orderId);
        } finally {
            lock.unlock();
        }
    }

    /** 手动批量同步所有 enabled=true 的账号；不受“定时同步”开关影响。 */
    public Map<String, Object> syncEnabledAccounts() {
        List<XianyuSellerAccount> accounts = accountRepository.selectList(
                new LambdaQueryWrapper<XianyuSellerAccount>()
                        .eq(XianyuSellerAccount::getEnabled, true)
                        .orderByAsc(XianyuSellerAccount::getId));
        List<Map<String, Object>> details = new ArrayList<>();
        int success = 0;
        int failed = 0;
        int upserted = 0;
        int updated = 0;
        int skipped = 0;
        int filtered = 0;
        int unchanged = 0;
        int collisions = 0;
        int detailFailed = 0;

        for (XianyuSellerAccount account : accounts) {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("accountId", account.getId());
            detail.put("accountName", account.getName());
            try {
                Map<String, Object> result = sync(account.getId());
                boolean ok = Boolean.TRUE.equals(result.get("success"));
                detail.put("success", ok);
                detail.putAll(result);
                upserted += number(result.get("upserted"));
                updated += number(result.get("updated"));
                skipped += number(result.get("skipped"));
                filtered += number(result.get("filtered"));
                unchanged += number(result.get("unchanged"));
                collisions += number(result.get("collisions"));
                detailFailed += number(result.get("detailFailed"));
                if (ok) {
                    success++;
                } else {
                    failed++;
                }
            } catch (Exception e) {
                failed++;
                detail.put("success", false);
                detail.put("message", safeMessage(e));
                log.error("批量同步闲鱼卖家账号失败（账号={}）: {}", account.getName(), safeMessage(e));
            }
            details.add(detail);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", accounts.size());
        out.put("success", success);
        out.put("failed", failed);
        out.put("upserted", upserted);
        out.put("updated", updated);
        out.put("skipped", skipped);
        out.put("filtered", filtered);
        out.put("unchanged", unchanged);
        out.put("collisions", collisions);
        out.put("detailFailed", detailFailed);
        out.put("accounts", details);
        return out;
    }

    private static int number(Object value) {
        return value instanceof Number ? ((Number) value).intValue() : 0;
    }

    public List<XianyuSellerAccount> listEnabledSyncAccounts() {
        return accountRepository.selectList(new LambdaQueryWrapper<XianyuSellerAccount>()
                .eq(XianyuSellerAccount::getEnabled, true)
                .eq(XianyuSellerAccount::getSyncEnabled, true));
    }

    /** 红点仅统计当前启用且已明确判定会话过期的账号。 */
    public long expiredAlertCount() {
        Long count = accountRepository.selectCount(new LambdaQueryWrapper<XianyuSellerAccount>()
                .eq(XianyuSellerAccount::getEnabled, true)
                .eq(XianyuSellerAccount::getSessionStatus, "EXPIRED"));
        return count == null ? 0L : count;
    }

    /**
     * 独立 Cookie 身份心跳。已有成功检查不足配置间隔的账号跳过，
     * 同账号正在同步时不等待也不重复请求。
     */
    public Map<String, Object> keepAliveConfiguredAccounts() {
        List<XianyuSellerAccount> accounts = accountRepository.selectList(
                new LambdaQueryWrapper<XianyuSellerAccount>()
                        .eq(XianyuSellerAccount::getEnabled, true)
                        .isNotNull(XianyuSellerAccount::getCookie)
                        .ne(XianyuSellerAccount::getCookie, "")
                        .orderByAsc(XianyuSellerAccount::getId));
        int checked = 0;
        int skipped = 0;
        int failed = 0;
        for (XianyuSellerAccount account : accounts) {
            int minInterval = Math.max(1, properties.getKeepAliveMinIntervalMinutes());
            if ("VALID".equals(account.getSessionStatus()) && account.getSessionCheckedTime() != null
                    && account.getSessionCheckedTime().isAfter(LocalDateTime.now().minusMinutes(minInterval))) {
                skipped++;
                continue;
            }
            ReentrantLock lock = syncLocks.computeIfAbsent(account.getId(), key -> new ReentrantLock());
            if (!lock.tryLock()) {
                skipped++;
                continue;
            }
            long started = System.currentTimeMillis();
            try {
                mtopClient.ensureAccountSessionLoaded(account.getId(), account.getCookie());
                Map<String, Object> identity = mtopClient.verifyAccountSession(account.getId());
                refreshMerchantAvatar(account, identity);
                checked++;
                log.info("闲鱼卖家 Cookie 身份心跳成功（accountId={}, elapsedMs={}, hasShopName={}, hasAvatar={}）",
                        account.getId(), System.currentTimeMillis() - started,
                        StringUtils.hasText((String) identity.get("displayName")),
                        StringUtils.hasText((String) identity.get("avatar")));
            } catch (Exception e) {
                failed++;
                log.warn("闲鱼卖家 Cookie 保活失败（accountId={}, elapsedMs={}, category={}）", account.getId(),
                        System.currentTimeMillis() - started, safeMessage(e));
            } finally {
                lock.unlock();
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", accounts.size());
        out.put("checked", checked);
        out.put("skipped", skipped);
        out.put("failed", failed);
        return out;
    }

    /** 立即检测单账号 Cookie，并返回店铺身份摘要；不拉订单，仅增量回写非空店铺头像。 */
    public Map<String, Object> checkSession(Long id) {
        ReentrantLock lock = syncLocks.computeIfAbsent(id, key -> new ReentrantLock());
        lock.lock();
        try {
            XianyuSellerAccount account = requireById(id);
            validateStoredIdentity(account);
            mtopClient.ensureAccountSessionLoaded(account.getId(), account.getCookie());
            Map<String, Object> identity = mtopClient.verifyAccountSession(account.getId());
            refreshMerchantAvatar(account, identity);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("sessionStatus", "VALID");
            out.put("checkedTime", LocalDateTime.now());
            out.putAll(identity);
            return out;
        } catch (com.dji.exception.SellerSessionExpiredException e) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("sessionStatus", "EXPIRED");
            out.put("checkedTime", LocalDateTime.now());
            out.put("message", safeMessage(e));
            return out;
        } catch (Exception e) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("sessionStatus", "ERROR");
            out.put("checkedTime", LocalDateTime.now());
            out.put("message", safeMessage(e));
            return out;
        } finally {
            lock.unlock();
        }
    }

    public void recordSyncResult(Long id, boolean success, String message) {
        try {
            XianyuSellerAccount update = new XianyuSellerAccount();
            update.setId(id);
            update.setLastSyncTime(LocalDateTime.now());
            update.setLastSyncSuccess(success);
            update.setLastSyncMessage(message != null && message.length() > 500
                    ? message.substring(0, 500) : message);
            accountRepository.updateById(update);
        } catch (Exception e) {
            log.warn("记录账号[{}]同步结果失败: {}", id, e.getMessage());
        }
    }

    private static String summarize(java.util.Map<String, Object> result) {
        Object message = result.get("message");
        if (message != null) {
            return String.valueOf(message);
        }
        return String.format("upserted=%s, updated=%s, unchanged=%s, filtered=%s, collisions=%s, detailFailed=%s",
                result.get("upserted"), result.get("updated"), result.get("unchanged"), result.get("filtered"),
                result.get("collisions"), result.get("detailFailed"));
    }

    private void validateStoredIdentity(XianyuSellerAccount account) {
        if (!Boolean.TRUE.equals(account.getEnabled())) {
            throw new IllegalArgumentException("账号[" + account.getName() + "]已停用");
        }
        String hash = XianyuSellerMtopClient.sessionIdentityHash(account.getCookie());
        if (!hash.equals(account.getSessionIdentityHash())) {
            XianyuSellerAccount update = new XianyuSellerAccount();
            update.setId(account.getId());
            update.setSessionIdentityHash(hash);
            accountRepository.updateById(update);
            account.setSessionIdentityHash(hash);
        }
    }

    private static String safeMessage(Throwable error) {
        String value = error != null ? error.getMessage() : null;
        if (!StringUtils.hasText(value)) {
            return error != null ? error.getClass().getSimpleName() : "同步失败";
        }
        return XianyuSellerMtopClient.redact(value);
    }

    /** Cookie 检查成功时只更新非空头像；资料写入故障不能影响 Cookie 有效性结果。 */
    private void refreshMerchantAvatar(XianyuSellerAccount account, Map<String, Object> identity) {
        if (account == null || identity == null || account.getPlatformMerchantId() == null) {
            return;
        }
        Object value = identity.get("avatar");
        String avatar = value == null ? null : String.valueOf(value).trim();
        if (!StringUtils.hasText(avatar)) {
            return;
        }
        try {
            platformMerchantService.refreshShopAvatar(account.getPlatformMerchantId(), avatar);
        } catch (Exception e) {
            log.warn("闲鱼卖家账号[{}]店铺头像回写失败: {}", account.getId(), safeMessage(e));
        }
    }

    private static void afterCommit(final Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    private XianyuSellerAccountVO toVO(XianyuSellerAccount a) {
        XianyuSellerAccountVO vo = new XianyuSellerAccountVO();
        vo.setId(a.getId());
        vo.setBenefitItemIds(com.dji.service.benefit.BenefitPolicy.products(a));
        vo.setPlatformMerchantId(a.getPlatformMerchantId());
        PlatformMerchant merchant = a.getPlatformMerchantId() == null || platformMerchantService == null
                ? null : platformMerchantService.getById(a.getPlatformMerchantId());
        Platform parent = merchant == null || platformRepository == null ? null : platformRepository.selectById(merchant.getPlatformId());
        vo.setPlatformMerchantName(merchant != null ? merchant.getName() : a.getName());
        vo.setPlatformId(parent != null ? parent.getId() : null);
        vo.setPlatformName(parent != null ? parent.getName() : null);
        vo.setShopAvatarUrl(merchant != null ? merchant.getShopAvatarUrl() : null);
        vo.setName(vo.getPlatformMerchantName());
        vo.setCookieConfigured(a.getCookie() != null && !a.getCookie().trim().isEmpty());
        vo.setCookieUpdatedTime(a.getCookieUpdatedTime());
        vo.setSessionStatus(StringUtils.hasText(a.getSessionStatus()) ? a.getSessionStatus() : "UNKNOWN");
        vo.setSessionCheckedTime(a.getSessionCheckedTime());
        vo.setSessionErrorCode(a.getSessionErrorCode());
        vo.setEnabled(a.getEnabled());
        vo.setSyncEnabled(a.getSyncEnabled());
        vo.setAutoSyncRentalEnabled(Boolean.TRUE.equals(a.getAutoSyncRentalEnabled()));
        vo.setLastSyncTime(a.getLastSyncTime());
        vo.setLastSyncSuccess(a.getLastSyncSuccess());
        vo.setLastSyncMessage(a.getLastSyncMessage());
        return vo;
    }
}
