package com.dji.common.dto.xianguanjia;

import lombok.Data;

/** 闲管家去程发货请求（仓库 → 买家）。归还物流走闲鱼官方 lease_info，这个接口管不到。 */
@Data
public class XianguanjiaShipRequest {
    private String expressCode;
    private String expressName;
    private String waybillNo;
    /** 本系统地址库里的发货地址ID，不传就退回闲管家后台默认发货地址 */
    private Long senderAddressId;
}
