package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("profit_share_settlement")
public class ProfitShareSettlement extends BasePojo {

    private Long groupId;

    private String month;

    private String status;

    private LocalDateTime settleTime;

    private String resultData;
}
