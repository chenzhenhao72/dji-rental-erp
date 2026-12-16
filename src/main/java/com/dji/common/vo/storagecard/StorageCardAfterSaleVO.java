package com.dji.common.vo.storagecard;

import lombok.Data;
import java.time.LocalDateTime;

/** 普通接口只返回售后流程状态，不包含核验金额。 */
@Data
public class StorageCardAfterSaleVO {
    private String id;
    private String itemId;
    private String issueType;
    private String issueDescription;
    private String returnTrackingNo;
    private String verificationStatus;
    private Long version;
    private LocalDateTime createTime;
}
