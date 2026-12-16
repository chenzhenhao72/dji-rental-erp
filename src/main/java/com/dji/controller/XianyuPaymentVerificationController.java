package com.dji.controller;

import com.dji.common.Result;
import com.dji.common.dto.xianyu.seller.XianyuPaymentVerifyRequest;
import com.dji.service.XianyuAgentSignatureVerifier;
import com.dji.service.XianyuPaymentVerificationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/api/xianyu/payment")
@RequiredArgsConstructor
public class XianyuPaymentVerificationController {
    private final XianyuAgentSignatureVerifier signatures;
    private final XianyuPaymentVerificationService payments;
    private final ObjectMapper mapper;

    @PostMapping("/verify")
    public Result<Map<String, Object>> verify(
            @RequestHeader(value="X-Erp-Ingest-Key", required=false) String key,
            @RequestHeader(value="X-Erp-Timestamp", required=false) String timestamp,
            @RequestHeader(value="X-Erp-Nonce", required=false) String nonce,
            @RequestHeader(value="X-Erp-Signature", required=false) String signature,
            @RequestHeader(value="X-Erp-Agent-Id", required=false) String agentId,
            @RequestBody(required=false) String body) {
        String raw = body == null ? "" : body;
        String error = signatures.verifyPayment(key, timestamp, nonce, signature, agentId, raw);
        if (error != null) return Result.unauthorized("payment_signature_invalid");
        XianyuPaymentVerifyRequest request;
        try { request = mapper.readValue(raw, XianyuPaymentVerifyRequest.class); }
        catch (Exception e) { return Result.fail("invalid_request"); }
        if (request == null || agentId == null || !agentId.equals(request.getAgentAccountId())) {
            return Result.fail("agent_identity_mismatch");
        }
        try { return Result.ok(payments.verify(request)); }
        catch (Exception e) { return Result.fail("payment_verification_unavailable"); }
    }
}
