package com.dji.common.dto.storagecard;

import lombok.Data;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Size;

/** 整单退货险退货登记，仅接收退货运单号与订单乐观锁版本。 */
@Data
public class StorageCardInsuredReturnDTO {
    @NotNull private Long orderVersion;
    @NotBlank @Size(max = 100) private String returnTrackingNo;
}
