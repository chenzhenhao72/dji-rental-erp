package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("xgj_region")
public class XgjRegion extends BasePojo {

    private Integer provId;
    private String provName;
    private Integer cityId;
    private String cityName;
    private Integer areaId;
    private String areaName;
}
