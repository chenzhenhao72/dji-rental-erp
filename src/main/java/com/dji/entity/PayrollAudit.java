package com.dji.entity;
import lombok.*;
import com.baomidou.mybatisplus.annotation.*;
import java.math.BigDecimal;
import java.time.*;
@Data @EqualsAndHashCode(callSuper=true) @TableName("payroll_audit") public class PayrollAudit extends BasePojo    {
    private Long monthId;
    private String action;
    private String beforeJson;
    private String afterJson;
    private Long actorId;
    private LocalDateTime occurredAt;
}
