package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import java.math.BigDecimal;

/**
 * 分账组成员
 * 成本比例：所有成员成本比例之和必须=1
 * 利润比例：所有成员利润比例之和必须=1
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("profit_share_member")
public class ProfitShareMember extends BasePojo {

    /** 分账组ID */
    private Long groupId;

    /** 用户ID */
    private Long userId;

    /** 用户名称（冗余字段） */
    private String userName;

    /** 成本分账比例（所有成员之和=1） */
    private BigDecimal costRatio;

    /** 利润分账比例（所有成员之和=1） */
    private BigDecimal profitRatio;
}
