package com.dji.common.vo.logisticsbill;

import com.dji.entity.LogisticsBillBatch;
import com.dji.entity.LogisticsBillItem;
import lombok.Data;

import java.util.List;

@Data
public class LogisticsBillPreviewVO {
    private LogisticsBillBatch batch;
    private List<LogisticsBillItem> items;
    private boolean duplicateFile;
}
