package com.dji.common.dto.storagecard;

import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;
import java.time.LocalDate;

@Data
public class StorageCardOrderQueryDTO {
    private Long current = 1L;
    private Long size = 20L;
    private String keyword;
    private Long platformMerchantId;
    private Long creatorUserId;
    private String fulfillmentMethod;
    private Boolean hasTrackingNo;
    private String accountingStatus;
    private Boolean includeDeleted;
    @DateTimeFormat(pattern = "yyyy-MM-dd") private LocalDate startDate;
    @DateTimeFormat(pattern = "yyyy-MM-dd") private LocalDate endDate;
}
