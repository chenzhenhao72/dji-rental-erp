package com.dji.common.dto.xianyu;

import lombok.Data;

import java.util.List;

@Data
public class XianyuGoods {
    private Integer quantity;
    private Long price;
    private Long productId;
    private Long itemId;
    private String outerId;
    private Long skuId;
    private String skuOuterId;
    private String skuText;
    private String title;
    private List<String> images;
    private String serviceSupport;
}
