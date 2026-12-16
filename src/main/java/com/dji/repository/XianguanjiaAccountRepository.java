package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.XianguanjiaAccount;
import org.springframework.stereotype.Repository;

/**
 * 闲管家店铺账号仓库（支持多店铺）。
 */
@Repository
public interface XianguanjiaAccountRepository extends BaseMapper<XianguanjiaAccount> {
}
