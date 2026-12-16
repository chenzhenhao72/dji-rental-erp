package com.dji.common.dto.xianyu.seller;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

import java.util.List;

/**
 * 卖家订单列表响应 data.module。
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class SoldOrderListModule {
    private List<SoldOrderItem> items;
    /** 是否还有下一页（真实响应可能是 boolean / string / number） */
    private Object nextPage;
    /** 总数量（真实响应可能是 number / string） */
    private Object totalCount;
    /** 当前页命中租赁订单规则的数量（由本地实时查询过滤后填充） */
    private Integer matchedCount;
    /** 当前页因关闭/取消状态或标题关键字不匹配而过滤的数量 */
    private Integer filteredCount;

    public boolean isNextPage() {
        if (nextPage == null) return false;
        if (nextPage instanceof Boolean) return (Boolean) nextPage;
        String s = String.valueOf(nextPage).trim();
        return "true".equalsIgnoreCase(s) || "1".equals(s);
    }

    public long totalCountValue() {
        if (totalCount == null) return 0L;
        try {
            return Long.parseLong(String.valueOf(totalCount).trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }
}
