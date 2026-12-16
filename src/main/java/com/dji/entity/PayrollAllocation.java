package com.dji.entity;
import lombok.*;
import com.baomidou.mybatisplus.annotation.*;
import java.math.BigDecimal;
import java.time.*;
@Data @EqualsAndHashCode(callSuper=true) @TableName("payroll_allocation") public class PayrollAllocation extends BasePojo    {
    private Long monthId;
    private Long revision;
    private Long equipmentId;
    private String equipmentSn;
    private String equipmentName;
    private Long categoryId;
    private BigDecimal purchasePrice;
    private LocalDate heldFrom;
    private LocalDate heldTo;
    private Integer heldDays;
    private BigDecimal weight;
    private BigDecimal amount;
}
