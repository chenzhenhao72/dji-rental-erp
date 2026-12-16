package com.dji.controller;

import com.dji.common.Result;
import com.dji.common.dto.xianyu.seller.XianyuOrderExclusionsRequest;
import com.dji.service.XianyuAgentSignatureVerifier;
import com.dji.service.XianyuRentalOrderExclusionStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@Api(tags = "闲鱼自动转单排除配置")
@RestController
@RequestMapping("/api/xianyu/order-sync")
@RequiredArgsConstructor
public class XianyuOrderExclusionController {
    private final XianyuAgentSignatureVerifier signatureVerifier;
    private final XianyuRentalOrderExclusionStore exclusionStore;
    private final ObjectMapper objectMapper;

    @Value("${xianyu.order-sync.exclusions-agent-id:codex-xianyu-agent}")
    private String allowedAgentId;

    @ApiOperation("原子同步 Agent 商品 ID 排除清单")
    @PutMapping("/exclusions")
    public Result<Map<String, Object>> update(
            @RequestHeader(value = "X-Erp-Ingest-Key", required = false) String ingestKey,
            @RequestHeader(value = "X-Erp-Timestamp", required = false) String timestamp,
            @RequestHeader(value = "X-Erp-Nonce", required = false) String nonce,
            @RequestHeader(value = "X-Erp-Signature", required = false) String signature,
            @RequestHeader(value = "X-Erp-Agent-Id", required = false) String agentId,
            @RequestBody(required = false) String body) {
        String rawBody = body == null ? "" : body;
        String error = signatureVerifier.verifyOrderExclusions(
                ingestKey, timestamp, nonce, signature, agentId, rawBody);
        if (error != null) return Result.fail(error);
        try {
            XianyuOrderExclusionsRequest request = objectMapper.readValue(
                    rawBody, XianyuOrderExclusionsRequest.class);
            if (agentId == null || !agentId.equals(allowedAgentId)
                    || request.getAgentId() == null || !agentId.equals(request.getAgentId())) {
                return Result.fail("order_exclusion_agent_mismatch");
            }
            exclusionStore.replaceItemIds(request.getItemIds(), request.getRevision());
            Map<String, Object> ack = new LinkedHashMap<String, Object>();
            ack.put("agentId", agentId);
            ack.put("revision", exclusionStore.revision());
            ack.put("itemCount", exclusionStore.excludedItemIds().size());
            return Result.ok(ack);
        } catch (IllegalArgumentException | IllegalStateException e) {
            return Result.fail(e.getMessage());
        } catch (Exception e) {
            return Result.fail("order_exclusion_body_invalid");
        }
    }
}
