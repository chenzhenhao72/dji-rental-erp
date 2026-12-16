package com.dji.repository;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dji.entity.Equipment;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Repository;
import java.util.Collection;
import java.util.List;

@Repository
public interface EquipmentRepository extends BaseMapper<Equipment> {

    /** 显式列清单，新增字段务必同步到下面每一条查询，否则实体里会是 null。 */
    String COLUMNS = "id, sn, category_id, name, current_holder_type, current_holder_user_id, "
            + "current_holder_name, status, activate_date, warranty_start, warranty_end, "
            + "purchase_date, price, purchaser_user_id, purchaser, description, qr_token, create_time, create_user, "
            + "modify_time, modify_user, delete_status";

    @Select("SELECT " + COLUMNS + " FROM eq_equipment WHERE delete_status = 0 AND sn = #{sn}")
    Equipment findBySn(@Param("sn") String sn);

    @Select("SELECT " + COLUMNS + " FROM eq_equipment WHERE delete_status = 0 AND id = #{id}")
    Equipment findById(@Param("id") Long id);

    /**
     * 自动绑机事务使用：锁定设备行，确保同一设备的“重查档期 + 插单”串行执行。
     */
    @Select("SELECT " + COLUMNS + " FROM eq_equipment WHERE delete_status = 0 AND id = #{id} FOR UPDATE")
    Equipment findByIdForUpdate(@Param("id") Long id);

    /**
     * 锁定历史引用设备（包含已软删除记录）。订单取消或换机时旧引用只需尽量锁定，
     * 新选择的目标设备仍必须通过 {@link #findByIdForUpdate(Long)} 校验为有效设备。
     */
    @Select("SELECT " + COLUMNS + " FROM eq_equipment WHERE id = #{id} FOR UPDATE")
    Equipment findAnyByIdForUpdate(@Param("id") Long id);

    /** Historical reporting only; callers first scope the rental orders. Never use for allocation. */
    @Select({"<script>SELECT id, sn, name, category_id, delete_status FROM eq_equipment WHERE id IN",
            "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach></script>"})
    List<Equipment> findHistoricalByIds(@Param("ids") Collection<Long> ids);

    /** Preserve model attribution after archival without adding deleted equipment to active inventory. */
    @Select("SELECT id FROM eq_equipment WHERE category_id = #{categoryId}")
    List<Long> findHistoricalIdsByCategory(@Param("categoryId") Long categoryId);

    /** 扫码入口：二维码只携带 qr_token，凭它反查设备。 */
    @Select("SELECT " + COLUMNS + " FROM eq_equipment WHERE delete_status = 0 AND qr_token = #{qrToken}")
    Equipment findByQrToken(@Param("qrToken") String qrToken);
}
