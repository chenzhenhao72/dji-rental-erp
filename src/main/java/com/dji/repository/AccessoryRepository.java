package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.Accessory;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface AccessoryRepository extends BaseMapper<Accessory> {

    /** 显式列清单，实体新增字段务必同步到这里，否则查出来是 null（页面表现为「保存了但不回显」）。 */
    String COLUMNS = "id, name, sku, unit_price, total_qty, fit_all, image, remark, status, "
            + "create_time, create_user, modify_time, modify_user, delete_status";

    @Select("SELECT " + COLUMNS + " FROM eq_accessory WHERE delete_status = 0 AND id = #{id}")
    Accessory findById(@Param("id") Long id);

    /**
     * 下单校验库存前先锁住这批配件行。
     *
     * <p>没有这把锁，两张单会各自读到「还剩 1 件」然后都写入明细，库存直接超卖。
     * 必须按 id 升序取，否则并发下两个事务以相反顺序加锁会死锁。</p>
     */
    @Select("<script>"
            + "SELECT id FROM eq_accessory WHERE delete_status = 0 AND id IN "
            + "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>"
            + " ORDER BY id FOR UPDATE"
            + "</script>")
    List<Long> lockByIds(@Param("ids") List<Long> ids);
}
