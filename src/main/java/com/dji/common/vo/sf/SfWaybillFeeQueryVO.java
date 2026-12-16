package com.dji.common.vo.sf;

import com.dji.entity.SfWaybillFeeQuery;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 订单页面展示的顺丰费用补齐状态；不返回顺丰原始报文。 */
@Data
public class SfWaybillFeeQueryVO {
    private Long id;
    private String waybillNo;
    private String status;
    private Integer queryCount;
    private BigDecimal calculatedAmount;
    private String errorCode;
    private String errorMessage;
    private LocalDateTime lastAttemptAt;
    private LocalDateTime nextQueryAt;
    private LocalDateTime deliveredObservedAt;
    private LocalDateTime appliedAt;

    public static SfWaybillFeeQueryVO from(SfWaybillFeeQuery value) {
        if (value == null) return null;
        SfWaybillFeeQueryVO result = new SfWaybillFeeQueryVO();
        result.setId(value.getId());
        result.setWaybillNo(value.getWaybillNo());
        result.setStatus(value.getStatus());
        result.setQueryCount(value.getQueryCount());
        result.setCalculatedAmount(value.getCalculatedAmount());
        result.setErrorCode(value.getErrorCode());
        result.setErrorMessage(value.getErrorMessage());
        result.setLastAttemptAt(value.getLastAttemptAt());
        result.setNextQueryAt(value.getNextQueryAt());
        result.setDeliveredObservedAt(value.getDeliveredObservedAt());
        result.setAppliedAt(value.getAppliedAt());
        return result;
    }
}
