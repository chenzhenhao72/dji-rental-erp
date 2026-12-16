package com.dji.common.dto.logisticsbill;

import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;

@Data
public class LogisticsBillQueryDTO {
    private Long current = 1L;
    private Long size = 20L;
    private String carrierCode;
    private String sourceType;
    private String status;
    private String waybillNo;
    private String orderNo;
    private Long batchId;
    @DateTimeFormat(pattern = "yyyy-MM-dd")
    private LocalDate startDate;
    @DateTimeFormat(pattern = "yyyy-MM-dd")
    private LocalDate endDate;
}
