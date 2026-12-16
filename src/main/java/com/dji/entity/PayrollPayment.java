package com.dji.entity;
import lombok.*;
import com.baomidou.mybatisplus.annotation.*;
import java.math.BigDecimal;
import java.time.*;
@Data @EqualsAndHashCode(callSuper=true) @TableName("payroll_payment") public class PayrollPayment extends BasePojo    {
    private Long monthId;
    private Long employeeId;
    private Long payerUserId;
    private String payerName;
    private Long sourcePayerUserId;
    private BigDecimal amount;
    private LocalDate paymentDate;
    private String proofNote;
    private Long cashFlowId;
    private String requestId;
    private String payloadHash;
}
