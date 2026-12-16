package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.util.List;

/**
 * 配件档案 — 随机器一起租出去、用完要收回的东西（备用电池、ND 滤镜、充电器等）。
 *
 * <p><b>这里只存总数，不存可用数。</b>可用量 = totalQty − 占用中订单的数量之和，
 * 由 {@link com.dji.service.AccessoryStockResolver} 实时算。加减式库存并发下会算错，
 * 异常中断还会让数字永久漂移且无法自查；算出来的值天然自洽。</p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("eq_accessory")
public class Accessory extends BasePojo {

    /** 配件名称 */
    private String name;

    /** 配件编号 */
    private String sku;

    /** 单件租赁价 */
    private BigDecimal unitPrice;

    /** 库存总数 */
    private Integer totalQty;

    /**
     * 是否适配全部机型。
     * <p>用显式开关而不是「没配机型就算通用」：后者会让「忘了选」和「有意设为通用」
     * 变成同一种数据，事后分不清。</p>
     */
    private Boolean fitAll;

    /** 配件图片 */
    private String image;

    /** 备注 */
    private String remark;

    /** 是否启用；停用后不能再被新订单选用，已选的历史订单不受影响 */
    private Boolean status;

    /** 适配的机型 ID，fitAll = false 时生效 */
    @TableField(exist = false)
    private List<Long> categoryIds;

    /** 适配机型名称，仅用于列表展示 */
    @TableField(exist = false)
    private List<String> categoryNames;

    /** 占用中的数量（在租 + 已下单未发货） */
    @TableField(exist = false)
    private Integer occupiedQty;

    /** 可用数量 = totalQty − occupiedQty */
    @TableField(exist = false)
    private Integer availableQty;
}
