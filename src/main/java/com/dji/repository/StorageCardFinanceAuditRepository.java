package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.StorageCardFinanceAudit;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.stereotype.Repository;

@Mapper
@Repository
public interface StorageCardFinanceAuditRepository extends BaseMapper<StorageCardFinanceAudit> { }
