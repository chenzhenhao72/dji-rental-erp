package com.dji.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** 定时清理已取消租赁订单时保存的只读摘要。 */
@Data
@TableName("cancelled_order_cleanup_history")
public class CancelledOrderCleanupHistory {

    /** 一张租赁订单只会被逻辑删除一次，直接使用原订单 ID 保证幂等。 */
    @TableId(value = "rental_order_id", type = IdType.INPUT)
    private Long rentalOrderId;

    private String orderNo;
    private String equipmentSn;
    private String equipmentName;
    private String customerName;
    private LocalDate startDate;
    private LocalDate endDate;
    private Integer rentalDays;
    private Long originalCreateUser;
    private LocalDateTime cancelledAt;
    private LocalDateTime deletedAt;
    private String taskBatch;
    private String cleanupType;
}
