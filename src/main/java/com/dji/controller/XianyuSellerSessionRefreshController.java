package com.dji.controller;

import com.dji.common.Result;
import com.dji.common.dto.xianyu.seller.SellerSessionRefreshRequest;
import com.dji.service.XianyuAgentSignatureVerifier;
import com.dji.service.XianyuSellerAccountService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@Api(tags = "闲鱼卖家会话续签")
@RestController
@RequestMapping("/api/xianyu/seller/session")
@RequiredArgsConstructor
public class XianyuSellerSessionRefreshController {
    private final XianyuAgentSignatureVerifier signatureVerifier;
    private final XianyuSellerAccountService accountService;
    private final ObjectMapper objectMapper;

    @ApiOperation("Agent 自动续签卖家 Cookie（HMAC）")
    @PostMapping("/refresh")
    public Result<Map<String, Object>> refresh(
            @RequestHeader(value = "X-Erp-Ingest-Key", required = false) String ingestKey,
            @RequestHeader(value = "X-Erp-Timestamp", required = false) String timestamp,
            @RequestHeader(value = "X-Erp-Nonce", required = false) String nonce,
            @RequestHeader(value = "X-Erp-Signature", required = false) String signature,
            @RequestHeader(value = "X-Erp-Agent-Id", required = false) String agentId,
            @RequestBody(required = false) String body) {
        String rawBody = body == null ? "" : body;
        String error = signatureVerifier.verifySellerSessionRefresh(ingestKey, timestamp, nonce, signature, agentId, rawBody);
        if (error != null) return Result.fail(error);
        try {
            SellerSessionRefreshRequest request = objectMapper.readValue(rawBody, SellerSessionRefreshRequest.class);
            return Result.ok(accountService.refreshCookieFromAgent(
                    request.getSellerName(), request.getAgentAccountId(), request.getCookie()));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return Result.fail(e.getMessage());
        } catch (Exception e) {
            return Result.fail("Cookie 续签请求体格式无效");
        }
    }
}
