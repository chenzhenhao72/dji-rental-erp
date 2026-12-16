package com.dji.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("logistics_company")
public class LogisticsCompany extends BasePojo {

    private String name;
    private String code;
    private String contact;
    private String mobile;
    private String address;
    private String description;
    /** 顺丰路由查询尾号策略，逗号分隔；CUSTOMER 表示订单客户手机号后四位。 */
    private String sfPhoneSuffixes;
    private Integer sort;
    private Boolean status;
}
