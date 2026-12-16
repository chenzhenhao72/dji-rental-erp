package com.dji.controller;

import com.dji.common.Result;
import com.dji.common.dto.xianyu.seller.XianyuReconcileCandidatesRequest;
import com.dji.common.dto.xianyu.seller.XianyuReconcileCandidatesResponse;
import com.dji.service.XianyuAgentSignatureVerifier;
import com.dji.service.XianyuReconcileService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Api(tags = "闲鱼漏单对账")
@RestController
@RequestMapping("/api/xianyu/reconcile")
@RequiredArgsConstructor
public class XianyuReconcileController {
    private final XianyuAgentSignatureVerifier signatureVerifier;
    private final XianyuReconcileService reconcileService;
    private final ObjectMapper objectMapper;

    @ApiOperation("查询最近 48 小时待发货且未关联的候选订单")
    @PostMapping("/candidates")
    public Result<XianyuReconcileCandidatesResponse> candidates(
            @RequestHeader(value = "X-Erp-Ingest-Key", required = false) String ingestKey,
            @RequestHeader(value = "X-Erp-Timestamp", required = false) String timestamp,
            @RequestHeader(value = "X-Erp-Nonce", required = false) String nonce,
            @RequestHeader(value = "X-Erp-Signature", required = false) String signature,
            @RequestHeader(value = "X-Erp-Agent-Id", required = false) String agentId,
            @RequestBody(required = false) String body) {
        String rawBody = body == null ? "" : body;
        String error = signatureVerifier.verifyReconcile(
                ingestKey, timestamp, nonce, signature, agentId, rawBody);
        if (error != null) return Result.fail(error);
        try {
            XianyuReconcileCandidatesRequest request = objectMapper.readValue(
                    rawBody, XianyuReconcileCandidatesRequest.class);
            if (agentId == null || !agentId.trim().equals(request.getAgentAccountId())) {
                return Result.fail("Agent 账号标识不匹配");
            }
            return Result.ok(reconcileService.candidates(request));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return Result.fail(e.getMessage());
        } catch (Exception e) {
            return Result.fail("对账请求体格式无效");
        }
    }
}
