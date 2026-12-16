package com.dji.entity;
import lombok.*;
import com.baomidou.mybatisplus.annotation.*;
import java.math.BigDecimal;
import java.time.*;
@Data @EqualsAndHashCode(callSuper=true) @TableName("payroll_month") public class PayrollMonth extends BasePojo    {
    @TableField("payroll_month")  @com.fasterxml.jackson.annotation.JsonProperty("month")  private String month;
    private String status;
    private Long revision;
    private BigDecimal totalAmount;
    @TableField(updateStrategy=FieldStrategy.IGNORED)     private LocalDateTime confirmedAt;
    @TableField(updateStrategy=FieldStrategy.IGNORED)     private Long confirmedBy;
    private String sourceSite;
    private Long sourceMonthId;
    private Long sourceRevision;
    private String sourceHash;
}
