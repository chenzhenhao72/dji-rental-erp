package com.dji.common.dto.xianyu;

import lombok.Data;

@Data
public class XianyuOrderDetail {
    private String orderNo;
    private Integer orderType;
    private Integer orderStatus;
    private Integer orderTime;
    private Long totalAmount;
    private Long payAmount;
    private Integer payTime;
    private String payNo;
    private Integer refundStatus;
    private Long refundAmount;
    private Integer refundTime;
    private String receiverName;
    private String receiverMobile;
    private String provName;
    private String cityName;
    private String areaName;
    private String townName;
    private String address;
    private String waybillNo;
    private String expressCode;
    private String expressName;
    private Integer expressFee;
    private Integer consignTime;
    private Integer consignType;
    private Integer confirmTime;
    private String cancelReason;
    private Integer cancelTime;
    private Integer createTime;
    private Integer updateTime;
    private String buyerEid;
    private String buyerNick;
    private String sellerEid;
    private String sellerName;
    private String sellerRemark;
    private Integer idleBizType;
    private Integer pinGroupStatus;
    private Boolean isTaxIncluded;
    private XianyuGoods goods;
}
