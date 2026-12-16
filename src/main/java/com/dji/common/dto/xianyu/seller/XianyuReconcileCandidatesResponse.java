package com.dji.common.dto.xianyu.seller;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class XianyuReconcileCandidatesResponse {
    private List<XianyuReconcileCandidate> candidates = new ArrayList<>();
    private String nextCursor;
}
