package com.dji.common.dto.sourceorder;

import lombok.Data;

/** 一条人工转入请求中的来源快照。 */
@Data
public class SourceOrderImportItemDTO {
    /** SELLER / XIANGUANJIA */
    private String sourceType;
    /** 来源快照主键；Long 由全局 JSON 配置序列化为字符串。 */
    private Long snapshotId;
}
