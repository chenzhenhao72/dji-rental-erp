package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("promoter")
public class Promoter extends BasePojo {

    private String name;
    private String phone;
    private String code;
    private BigDecimal markupRate;
    private BigDecimal commissionRate;
    private Integer status;
    private String remark;
    @JsonIgnore
    private String queryPassword;
}
