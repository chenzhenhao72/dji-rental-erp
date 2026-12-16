package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 顺丰费用查询的持久化熔断开关；A1004 时停止后续自动远程调用。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sf_fee_sync_control")
public class SfFeeSyncControl extends BasePojo {
    private String controlKey;
    private Boolean permissionCircuitOpen;
    private String lastErrorCode;
    private String lastErrorMessage;
}
