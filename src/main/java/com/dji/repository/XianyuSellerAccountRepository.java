package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.XianyuSellerAccount;
import org.springframework.stereotype.Repository;

/**
 * 闲鱼卖家账号仓库（支持多账号同步）。
 */
@Repository
public interface XianyuSellerAccountRepository extends BaseMapper<XianyuSellerAccount> {
    @org.apache.ibatis.annotations.Select("SELECT * FROM xianyu_seller_account WHERE id=#{id} AND delete_status=0 FOR UPDATE")
    XianyuSellerAccount lockById(@org.apache.ibatis.annotations.Param("id") Long id);

}
