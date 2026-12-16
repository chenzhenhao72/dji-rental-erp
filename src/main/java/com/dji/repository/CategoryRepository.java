package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.Category;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

@Repository
public interface CategoryRepository extends BaseMapper<Category> {

    /** 显式列清单，实体新增字段务必同步到这里，否则查出来是 null（页面表现为「保存了但不回显」）。 */
    String COLUMNS = "id, name, code, description, sort, status, price_1d, price_3d, price_7d, "
            + "price_14d, price_30d, image, deposit_price, exchange_price, usage_guide, param_tips, "
            + "guide_sections, create_time, create_user, modify_time, modify_user, delete_status";

    @Select("SELECT " + COLUMNS + " FROM eq_category WHERE delete_status = 0 AND code = #{code}")
    Category findByCode(@Param("code") String code);

    @Select("SELECT " + COLUMNS + " FROM eq_category WHERE delete_status = 0 AND id = #{id}")
    Category findById(@Param("id") Long id);

    /** 自动绑机按分类串行，避免不同候选排序导致多设备锁死锁。 */
    @Select("SELECT id, name, code, status, delete_status FROM eq_category WHERE delete_status = 0 AND id = #{id} FOR UPDATE")
    Category findByIdForUpdate(@Param("id") Long id);
}
