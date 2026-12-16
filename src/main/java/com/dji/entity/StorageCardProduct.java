package com.dji.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import java.math.BigDecimal;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("storage_card_product")
public class StorageCardProduct extends BasePojo {
    private String productName;
    private String specification;
    private BigDecimal suggestedPrice;
    private BigDecimal defaultCost;
    private Integer sort;
    private Boolean status;
    private String remark;
}
