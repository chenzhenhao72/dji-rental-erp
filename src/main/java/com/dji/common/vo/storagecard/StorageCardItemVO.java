package com.dji.common.vo.storagecard;

import lombok.Data;
import java.math.BigDecimal;

@Data
public class StorageCardItemVO {
    private String id;
    private Integer lineNo;
    private String productName;
    private String specification;
    private Integer quantity;
    private BigDecimal salesAmount;
}
