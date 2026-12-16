package com.dji.common.vo.storagecard;

import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** 普通订单安全视图；字段白名单刻意不包含任何成本、费率或利润。 */
@Data
public class StorageCardOrderVO {
    private String id;
    private String orderNo;
    private String externalOrderNo;
    private LocalDate businessDate;
    private String platformId;
    private String platformName;
    private String platformMerchantId;
    private String platformMerchantName;
    private String creatorUserId;
    private String creatorName;
    private String customerName;
    private String customerMobile;
    private String customerAddress;
    private String remark;
    private BigDecimal salesAmount;
    private String fulfillmentMethod;
    private String logisticsCompanyId;
    private String logisticsCompanyName;
    private String logisticsCompanyCode;
    private String trackingNo;
    private BigDecimal shippingCost;
    private String accountingStatus;
    private Long version;
    private Boolean deleteStatus;
    private List<StorageCardItemVO> items = new ArrayList<>();
    private List<StorageCardAfterSaleVO> afterSales = new ArrayList<>();
}
