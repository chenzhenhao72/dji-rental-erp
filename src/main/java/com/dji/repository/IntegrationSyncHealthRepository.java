package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.IntegrationSyncHealth;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface IntegrationSyncHealthRepository extends BaseMapper<IntegrationSyncHealth> {
}
