package com.dji.service.sf;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class SfApiResult {
    public enum Outcome { SUCCESS, PENDING_REVIEW, FAILED, UNKNOWN }

    private Outcome outcome;
    private String waybillNo;
    private Integer filterResult;
    private String errorCode;
    private String errorMessage;
    private boolean idempotent;
    private String rawResponse;

    public boolean isSuccess() {
        return outcome == Outcome.SUCCESS;
    }
}
