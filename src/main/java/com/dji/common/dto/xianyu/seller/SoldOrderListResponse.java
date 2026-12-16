package com.dji.common.dto.xianyu.seller;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;

/**
 * 卖家订单列表响应（对应响应体 data 节点）。
 * raw 保留完整原始 data 响应，不因标准化丢失未知字段。
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class SoldOrderListResponse {
    private SoldOrderListModule module;
    /** 完整原始 data 节点（脱敏输出由调用方控制） */
    private JsonNode raw;

    public boolean isNextPage() {
        return module != null && module.isNextPage();
    }
}
