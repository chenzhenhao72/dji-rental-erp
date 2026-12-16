package com.dji.common.dto.xianyu.seller;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import lombok.Data;

/**
 * 卖家订单列表项商品信息（module.items[].itemVO，真实接口字段）。
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class SoldOrderItemVO {
    private String title;
    private String itemPicUrl;
    @JsonDeserialize(using = ItemInfoLinesDeserializer.class)
    private java.util.List<String> itemInfoLines;
}
