package com.dji.common.dto.xianyu.seller;

import lombok.Data;

import java.util.List;

/** Full replacement snapshot owned by the configured Agent instance. */
@Data
public class XianyuOrderExclusionsRequest {
    private String agentId;
    private List<String> itemIds;
    private String revision;
}
