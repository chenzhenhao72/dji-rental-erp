package com.dji.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("deposit_platform")
public class DepositPlatform extends BasePojo {

    private String name;

    private BigDecimal feeRate;

    /** 每张新订单的固定免押费用，订单创建时快照。 */
    private BigDecimal fixedFee;

    private String code;

    private String remark;

    private Boolean isDefault;

    /** 父平台展示顺序，数值越小越靠前。 */
    private Integer sortOrder;

    public static final String CODE_NIUNIU = "NIUNIU";
    /** 闲鱼官方免押平台。 */
    public static final String CODE_XIANYU_OFFICIAL = "XYGFMY";
    public static final String CODE_XIANYU_CASH = "XIANYU_CASH";
    /** 身份证人工核验免押：牛牛免押走不通/客户不愿授权时的替代方案 */
    public static final String CODE_ID_CARD = "SFZ";
}
