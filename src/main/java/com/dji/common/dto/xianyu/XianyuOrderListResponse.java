package com.dji.common.dto.xianyu;

import lombok.Data;

import java.util.List;

@Data
public class XianyuOrderListResponse {
    private Integer code;
    private String msg;
    private Data data;

    @lombok.Data
    public static class Data {
        private List<XianyuOrderDetail> list;
        private Integer count;
        private Integer pageNo;
        private Integer pageSize;
    }
}
