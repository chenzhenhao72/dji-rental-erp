package com.dji.common.dto;

import lombok.Data;
import java.math.BigDecimal;
import java.util.List;

/**
 * 分账计算请求DTO
 */
@Data
public class ProfitShareCalculateDTO {

    /** 分账组ID */
    private Long groupId;

    /** 计算月份（格式：2026-01） */
    private String month;

    /** 收入总额 */
    private BigDecimal totalIncome;

    /** 成本列表 */
    private List<CostItem> costs;

    @Data
    public static class CostItem {
        /** 成本类型：1-快递费，2-免押码费，3-押金支出，4-资金流动 */
        private Integer type;
        /** 金额 */
        private BigDecimal amount;
        /** 创建人ID */
        private Long createUserId;
        /** 描述 */
        private String description;
    }
}
