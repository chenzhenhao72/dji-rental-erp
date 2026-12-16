package com.dji.common.dto;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
@Data public class PayrollDTO    {
    private String month;
    private String calculationToken;
    private Long revision;
    private List<Employee> employees;
    private String reason;
    private Long employeeId;
    private Long payerUserId;
    private BigDecimal amount;
    private LocalDate paymentDate;
    private String proofNote;
    private Long cashFlowId;
    private String requestId;
    @Data public static class Employee    {
        private BigDecimal baseAmount;
        private BigDecimal perOrderAmount;
        private Long userId;
        private BigDecimal amount;
        private String remark;
    }
}
