package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dji.common.vo.IntegrationSyncHealthVO;
import com.dji.entity.IntegrationSyncHealth;
import com.dji.repository.IntegrationSyncHealthRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Service
@RequiredArgsConstructor
public class IntegrationSyncHealthService {
    public static final String NIUNIU = "NIUNIU";
    public static final String XIANYU_SELLER = "XIANYU_SELLER";
    public static final String XIANGUANJIA = "XIANGUANJIA";
    private final IntegrationSyncHealthRepository repository;

    @Transactional
    public void record(String module, Long accountId, String triggerType, String status,
                       boolean globalEnabled, boolean accountEnabled, boolean accountSyncEnabled,
                       LocalDateTime scheduledTime, LocalDateTime startedTime, LocalDateTime finishedTime,
                       long durationMs, String errorSummary) {
        long key = accountId == null ? 0L : accountId;
        IntegrationSyncHealth row = repository.selectOne(new LambdaQueryWrapper<IntegrationSyncHealth>()
                .eq(IntegrationSyncHealth::getModule, module)
                .eq(IntegrationSyncHealth::getAccountKey, key)
                .last("LIMIT 1"));
        boolean isNew = row == null;
        if (isNew) {
            row = new IntegrationSyncHealth();
            row.setModule(module);
            row.setAccountKey(key);
            row.setDeleteStatus(false);
        }
        // MyBatis-Plus omits null values during INSERT. Populate all non-nullable
        // health fields before persisting a newly observed module/account pair.
        row.setTriggerType(triggerType);
        row.setStatus(status);
        row.setGlobalEnabled(globalEnabled);
        row.setAccountEnabled(accountEnabled);
        row.setAccountSyncEnabled(accountSyncEnabled);
        row.setScheduledTime(scheduledTime);
        row.setStartedTime(startedTime);
        row.setFinishedTime(finishedTime);
        row.setDurationMs(durationMs);
        row.setErrorSummary(limit(errorSummary));
        if (isNew) repository.insert(row);
        else repository.updateById(row);
    }

    public List<IntegrationSyncHealthVO> list(String module, int cadenceMinutes, boolean globalEnabled, List<AccountState> accounts) {
        List<IntegrationSyncHealth> rows = repository.selectList(new LambdaQueryWrapper<IntegrationSyncHealth>()
                .eq(IntegrationSyncHealth::getModule, module)
                .orderByAsc(IntegrationSyncHealth::getAccountKey));
        List<IntegrationSyncHealthVO> out = new ArrayList<>();
        if (accounts == null) accounts = Collections.emptyList();
        for (AccountState account : accounts) {
            IntegrationSyncHealth row = find(rows, account.id);
            out.add(toVO(module, account.id, cadenceMinutes, globalEnabled, account.enabled, account.syncEnabled, row));
        }
        if (out.isEmpty()) out.add(toVO(module, null, cadenceMinutes, globalEnabled, false, false, find(rows, 0L)));
        return out;
    }

    private IntegrationSyncHealth find(List<IntegrationSyncHealth> rows, Long key) {
        long wanted = key == null ? 0L : key;
        for (IntegrationSyncHealth row : rows) if (row.getAccountKey() != null && row.getAccountKey() == wanted) return row;
        return null;
    }

    private IntegrationSyncHealthVO toVO(String module, Long accountId, int cadenceMinutes, boolean globalEnabled,
                                         boolean accountEnabled, boolean accountSyncEnabled, IntegrationSyncHealth row) {
        IntegrationSyncHealthVO vo = new IntegrationSyncHealthVO();
        vo.setModule(module); vo.setAccountId(accountId); vo.setCadenceMinutes(cadenceMinutes);
        vo.setGlobalEnabled(globalEnabled); vo.setAccountEnabled(accountEnabled); vo.setAccountSyncEnabled(accountSyncEnabled);
        if (row != null) {
            vo.setLastScheduledTime(row.getScheduledTime()); vo.setLastStartedTime(row.getStartedTime());
            vo.setLastFinishedTime(row.getFinishedTime()); vo.setStatus(row.getStatus()); vo.setTriggerType(row.getTriggerType());
            vo.setDurationMs(row.getDurationMs()); vo.setErrorSummary(row.getErrorSummary());
        }
        LocalDateTime base = vo.getLastScheduledTime();
        if (base != null) vo.setNextExpectedTime(base.plusMinutes(cadenceMinutes));
        boolean eligible = globalEnabled && accountEnabled && accountSyncEnabled;
        vo.setDelayed(eligible && (base == null || base.plusMinutes(cadenceMinutes * 2L).isBefore(LocalDateTime.now())));
        if (vo.getStatus() == null) vo.setStatus(eligible ? "WAITING" : "SKIPPED");
        return vo;
    }

    private String limit(String value) { return value == null ? null : value.length() > 500 ? value.substring(0, 500) : value; }

    @lombok.Value
    public static class AccountState { Long id; boolean enabled; boolean syncEnabled; }
}
