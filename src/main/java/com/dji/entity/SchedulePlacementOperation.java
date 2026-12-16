package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** A transaction-local reservation becomes an immutable successful operation at commit. */
@Data @EqualsAndHashCode(callSuper = true)
@TableName("schedule_placement_operation")
public class SchedulePlacementOperation extends BasePojo {
    private Long actorId;
    private String idempotencyKey;
    private String requestHash;
    private Long rentalOrderId;
    private String planVersion;
    private String beforeJson;
    private String afterJson;
}
