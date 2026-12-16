package com.dji.common.vo.storagecard;

import lombok.Data;
import java.math.BigDecimal;

@Data
public class StorageCardProductVO {
    private String id;
    private String productName;
    private String specification;
    private BigDecimal suggestedPrice;
    private BigDecimal defaultCost;
    private Integer sort;
    private Boolean status;
    private String remark;
    private String createTime;
    private String modifyTime;
}
