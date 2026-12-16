package com.dji.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.dji.entity.LegacyHistorySettlementArchive;
import com.dji.repository.LegacyHistorySettlementArchiveRepository;
import com.dji.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class LegacyHistorySettlementArchiveService {

    private final LegacyHistorySettlementArchiveRepository repository;

    public Page<LegacyHistorySettlementArchive> page(long current, long size, String month) {
        if (!SecurityUtils.isAdmin()) throw new SecurityException("仅管理员可查看旧站历史分账");
        Page<LegacyHistorySettlementArchive> page = new Page<>(current, Math.min(Math.max(size, 1), 100));
        LambdaQueryWrapper<LegacyHistorySettlementArchive> query = new LambdaQueryWrapper<>();
        if (month != null && !month.trim().isEmpty()) query.eq(LegacyHistorySettlementArchive::getMonth, month.trim());
        query.orderByDesc(LegacyHistorySettlementArchive::getMonth)
                .orderByDesc(LegacyHistorySettlementArchive::getSettleTime)
                .orderByDesc(LegacyHistorySettlementArchive::getId);
        return repository.selectPage(page, query);
    }
}
