package com.dji.common.vo;

import com.dji.entity.DepositPlatformMerchant;
import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Data
public class DepositPlatformTreeVO {
    private Long id;
    private String name;
    private String code;
    private BigDecimal fixedFee;
    private List<DepositPlatformMerchant> merchants = new ArrayList<>();
}
