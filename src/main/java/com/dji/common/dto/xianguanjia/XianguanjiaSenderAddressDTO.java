package com.dji.common.dto.xianguanjia;

import lombok.Data;

/**
 * 闲管家发货地址新增/编辑请求。
 */
@Data
public class XianguanjiaSenderAddressDTO {
    private String label;
    private String contactName;
    private String contactMobile;
    private String provName;
    private String cityName;
    private String areaName;
    private String address;
    private Boolean isDefault;
    private Boolean enabled;
}
