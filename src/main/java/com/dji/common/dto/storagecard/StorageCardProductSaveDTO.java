package com.dji.common.dto.storagecard;

import lombok.Data;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;
import java.math.BigDecimal;

@Data
public class StorageCardProductSaveDTO {
    @NotBlank(message = "商品名称不能为空")
    @Size(max = 200, message = "商品名称最多200字符")
    private String productName;

    @NotBlank(message = "规格型号不能为空")
    @Size(max = 100, message = "规格型号最多100字符")
    private String specification;

    private BigDecimal suggestedPrice;
    private BigDecimal defaultCost;
    private Integer sort;
    private Boolean status;

    @Size(max = 500, message = "备注最多500字符")
    private String remark;
}
