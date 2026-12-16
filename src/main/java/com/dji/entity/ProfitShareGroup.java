package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 分账组
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("profit_share_group")
public class ProfitShareGroup extends BasePojo {

    /** 组名称 */
    private String name;

    /** 状态：0-禁用，1-启用 */
    private Integer status;

    /** 备注 */
    private String remark;
}
