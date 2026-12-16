package com.dji.common.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import java.util.Collections;
import java.util.List;

@Data
@AllArgsConstructor
public class NiuniuSyncResultVO {
    private int fetched;
    private int inserted;
    private int updated;
    private int autoLinked;
    /** SUCCESS, PARTIAL, or FAILED for aggregate calls; SUCCESS for one account. */
    private String status;
    private List<AccountResult> accounts;

    public NiuniuSyncResultVO(int fetched, int inserted, int updated, int autoLinked) {
        this(fetched, inserted, updated, autoLinked, "SUCCESS", Collections.<AccountResult>emptyList());
    }

    @Data
    @AllArgsConstructor
    public static class AccountResult {
        private Long accountId;
        private String status;
        private String error;
        private int fetched;
        private int inserted;
        private int updated;
        private int autoLinked;
    }
}
