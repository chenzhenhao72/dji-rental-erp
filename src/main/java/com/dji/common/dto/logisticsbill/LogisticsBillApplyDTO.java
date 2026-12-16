package com.dji.common.dto.logisticsbill;

import lombok.Data;

import javax.validation.constraints.NotEmpty;
import java.util.List;

@Data
public class LogisticsBillApplyDTO {
    @NotEmpty(message = "请选择需要回填的账单明细")
    private List<Long> itemIds;
}
