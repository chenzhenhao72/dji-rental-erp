package com.dji.common;

import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;
import java.time.LocalDate;
import java.util.List;

@Data
public class PageDTO {
    private Long current = 1L;
    private Long size = 10L;
    private String keyword;
    private Long categoryId;
    private String status;
    private String filterGroup;
    /** Ledger source filter: ALL, LEGACY, or LOCAL. */
    private String historySource = "ALL";
    /** Only for cash-flow drilldown: hide payroll payment proofs already recognized via salary. */
    private boolean reportOnly;
    /** 运营商户筛选；GET 查询以逗号分隔 ID 绑定为列表。 */
    private List<Long> platformMerchantIds;
    /** 当前运营商户归属用户筛选；服务端解析为对应的有效运营商户。 */
    private List<Long> ownerUserIds;
    private String sortProp;
    private String sortOrder;
    private Integer type;
    /** 数据范围：仅查指定创建人（服务端填充，非前端透传） */
    private Long createUser;

    @DateTimeFormat(pattern = "yyyy-MM-dd")
    private LocalDate startDate;

    @DateTimeFormat(pattern = "yyyy-MM-dd")
    private LocalDate endDate;
}
