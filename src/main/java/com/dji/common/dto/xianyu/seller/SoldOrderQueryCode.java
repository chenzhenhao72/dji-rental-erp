package com.dji.common.dto.xianyu.seller;

/**
 * 卖家订单查询类型。只实现已确认的取值，不臆造其他 queryCode。
 */
public enum SoldOrderQueryCode {
    /** 全部卖家订单 */
    ALL("ALL"),
    /** 待发货订单 */
    NOT_SHIP("NOT_SHIP");

    private final String code;

    SoldOrderQueryCode(String code) {
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
