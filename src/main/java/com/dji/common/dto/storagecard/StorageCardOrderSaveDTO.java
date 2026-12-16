package com.dji.common.dto.storagecard;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;
import javax.validation.Valid;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotEmpty;
import javax.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Data
public class StorageCardOrderSaveDTO {
    private String requestKey;
    private Long version;
    @NotNull @DateTimeFormat(pattern = "yyyy-MM-dd") private LocalDate businessDate;
    @NotNull private Long platformMerchantId;
    private String externalOrderNo;
    private String customerName;
    private String customerMobile;
    private String customerAddress;
    @NotBlank private String fulfillmentMethod;
    private Long logisticsCompanyId;
    private String trackingNo;
    private BigDecimal shippingCost;
    private String remark;
    @Valid @NotEmpty private List<StorageCardItemInputDTO> items = new ArrayList<>();
    private final Map<String, Object> unsupportedFields = new LinkedHashMap<>();

    @JsonAnySetter
    public void captureUnknown(String key, Object value) { unsupportedFields.put(key, value); }
}
