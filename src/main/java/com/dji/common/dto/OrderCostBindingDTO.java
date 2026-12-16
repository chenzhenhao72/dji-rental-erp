package com.dji.common.dto;

import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

/**
 * 独立更新成本归属；未传字段保持不变。
 * 推广佣金归属通过 clearPromoterCommissionUserId 显式清空，不影响推广员资料。
 */
@Data
public class OrderCostBindingDTO {
    /** 运营商户是收入和软件服务费归属的唯一权威来源。 */
    private Long platformMerchantId;
    /** 免押商户是押金服务费归属的唯一权威来源。 */
    private Long depositPlatformMerchantId;
    /** @deprecated 兼容旧响应结构，新请求不再据此写入收入归属。 */
    @Deprecated
    private Long incomeUserId;
    private Long expressUserId;
    private Long softwareFeeUserId;
    /** @deprecated 兼容旧响应结构，新请求不再据此写入押金服务费归属。 */
    @Deprecated
    private Long depositFeeUserId;
    private Long promoterCommissionUserId;

    @ApiModelProperty("true 时显式清空推广佣金归属")
    private Boolean clearPromoterCommissionUserId;
}
