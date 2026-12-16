package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.DepositPlatform;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

import java.util.List;

@Mapper
@Repository
public interface DepositPlatformRepository extends BaseMapper<DepositPlatform> {

    @Select("SELECT * FROM deposit_platform WHERE delete_status = 0 ORDER BY sort_order ASC, create_time DESC")
    List<DepositPlatform> findAll();

    @Select("SELECT * FROM deposit_platform WHERE code = #{code} AND delete_status = 0 LIMIT 1")
    DepositPlatform findByCode(@Param("code") String code);

    /**
     * 按名称模糊匹配，仅供 DepositPlatformService#initDefault 做"这个平台是不是已经有人
     * 手动建过了"的兜底检查——redeploy.sh 是先重建后端容器（触发这个 @PostConstruct）
     * 再跑数据库迁移，如果迁移里那条把手动创建的"身份证"平台 code 统一成 SFZ 的
     * UPDATE 还没来得及跑，单靠 findByCode(SFZ) 会误判"不存在"从而插入一条重复的。
     */
    @Select("SELECT * FROM deposit_platform WHERE delete_status = 0 AND name LIKE CONCAT('%', #{nameKeyword}, '%') LIMIT 1")
    DepositPlatform findByNameLike(@Param("nameKeyword") String nameKeyword);
}
