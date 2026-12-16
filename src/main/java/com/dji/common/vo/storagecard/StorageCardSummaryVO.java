package com.dji.common.vo.storagecard;

import lombok.Data;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Data
public class StorageCardSummaryVO {
    private BigDecimal salesAmount = BigDecimal.ZERO;
    private BigDecimal confirmedRefundAmount = BigDecimal.ZERO;
    private BigDecimal confirmedProfitAmount = BigDecimal.ZERO;
    private BigDecimal pendingSalesAmount = BigDecimal.ZERO;
    private BigDecimal reviewRequiredSalesAmount = BigDecimal.ZERO;
    private long pendingCount;
    private long reviewRequiredCount;
    private List<Group> byShop = new ArrayList<>();
    private List<Group> byCreator = new ArrayList<>();
    private List<OrderFinanceSummary> pageFinance = new ArrayList<>();
    @Data public static class OrderFinanceSummary {
        private String orderId;
        private String accountingStatus;
        private BigDecimal goodsCostAmount;
        private BigDecimal platformFeeAmount;
        private BigDecimal profitAmount;
        private Long financialBasisVersion;
        private Long confirmedBasisVersion;
    }
    @Data public static class Group {
        private String id;
        private String name;
        private BigDecimal salesAmount = BigDecimal.ZERO;
        private BigDecimal profitAmount = BigDecimal.ZERO;
        private long orderCount;
    }
}
