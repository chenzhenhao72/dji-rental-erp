package com.dji.common.vo.logisticsbill;

import com.dji.entity.LogisticsBillItem;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 订单页使用的最小物流账单投影，不暴露账号级账单或原始载荷。 */
@Data
public class LogisticsBillOrderStatusVO {
    private Long id;
    private Long batchId;
    private String sourceType;
    private String status;
    private BigDecimal amount;
    private String reasonCode;
    private String reasonMessage;
    private LocalDateTime appliedAt;
    private LocalDateTime rolledBackAt;

    public static LogisticsBillOrderStatusVO from(LogisticsBillItem item) {
        LogisticsBillOrderStatusVO result = new LogisticsBillOrderStatusVO();
        result.setId(item.getId());
        result.setBatchId(item.getBatchId());
        result.setSourceType(item.getSourceType());
        result.setStatus(item.getStatus());
        result.setAmount(item.getTotalAmount());
        result.setReasonCode(item.getReasonCode());
        result.setReasonMessage(item.getReasonMessage());
        result.setAppliedAt(item.getAppliedAt());
        result.setRolledBackAt(item.getRolledBackAt());
        return result;
    }
}
