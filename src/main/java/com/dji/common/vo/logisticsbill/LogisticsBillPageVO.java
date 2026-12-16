package com.dji.common.vo.logisticsbill;

import com.dji.entity.LogisticsBillItem;
import lombok.Data;

import java.util.List;

@Data
public class LogisticsBillPageVO {
    private List<LogisticsBillItem> records;
    private long total;
    private long current;
    private long size;
    private LogisticsBillSummaryVO summary;
}
