package com.dji.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/**
 * 配件适配机型关联表。
 * <p>只在 {@link Accessory#getFitAll()} 为 false 时生效；改配件时整体重建，不做增量比对。</p>
 * <p>纯关联表，不继承 BasePojo：没有审计价值，也不需要逻辑删除。</p>
 */
@Data
@TableName("eq_accessory_category")
public class AccessoryCategory {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long accessoryId;

    private Long categoryId;
}
