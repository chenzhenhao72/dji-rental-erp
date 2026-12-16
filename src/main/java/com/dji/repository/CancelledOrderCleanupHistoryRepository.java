package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.CancelledOrderCleanupHistory;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface CancelledOrderCleanupHistoryRepository extends BaseMapper<CancelledOrderCleanupHistory> {
}
