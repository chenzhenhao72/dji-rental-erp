package com.dji.common.dto.storagecard;

import lombok.Data;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import java.math.BigDecimal;

@Data
public class StorageCardAfterSaleVerifyDTO {
    /** 订单版本，用于防止核验依据在读取后发生变化。 */
    @NotNull private Long orderVersion;
    /** 售后事项版本。 */
    @NotNull private Long version;
    @NotBlank private String verificationStatus;
    private BigDecimal refundAmount;
    private BigDecimal platformFeeRefundAmount;
    private BigDecimal returnedGoodsCostAmount;
    private BigDecimal extraCostAmount;
    @NotBlank private String reason;
}
