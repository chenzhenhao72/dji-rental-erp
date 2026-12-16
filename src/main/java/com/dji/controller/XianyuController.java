package com.dji.controller;

import com.dji.common.Result;
import com.dji.common.RequiresPermission;
import com.dji.common.dto.xianyu.XianyuIngestRequest;
import com.dji.common.dto.xianyu.XianyuOrderListRequest;
import com.dji.common.dto.xianyu.XianyuOrderListResponse;
import com.dji.common.util.RedisUtil;
import com.dji.config.XianyuProperties;
import com.dji.service.XianyuApiService;
import com.dji.service.XianyuOrderIngestService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.web.bind.annotation.*;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Map;

@Api(tags = "闲鱼接口")
@RestController
@RequestMapping("/api/xianyu")
@RequiredArgsConstructor
@Slf4j
public class XianyuController {

    private final XianyuApiService xianyuApiService;
    private final XianyuOrderIngestService xianyuOrderIngestService;
    private final XianyuProperties xianyuProperties;
    private final ObjectMapper objectMapper;
    private final RedisUtil redisUtil;
    private final Environment environment;

    @ApiOperation("查询闲鱼订单列表")
    @PostMapping("/order/list")
    @RequiresPermission("xianyu:orderList")
    public Result<XianyuOrderListResponse> orderList(@RequestBody XianyuOrderListRequest request) {
        XianyuOrderListResponse response = xianyuApiService.queryOrderList(request);
        return Result.ok(response);
    }

    @ApiOperation("闲鱼已付款订单入库（生产要求 key + timestamp + nonce + HMAC 签名）")
    @PostMapping("/ingest")
    public Result<Map<String, Object>> ingest(
            @RequestHeader(value = "X-Erp-Ingest-Key", required = false) String ingestKey,
            @RequestHeader(value = "X-Erp-Timestamp", required = false) String timestamp,
            @RequestHeader(value = "X-Erp-Nonce", required = false) String nonce,
            @RequestHeader(value = "X-Erp-Signature", required = false) String signature,
            @RequestHeader(value = "X-Erp-Agent-Id", required = false) String agentId,
            @RequestBody(required = false) String body,
            HttpServletRequest servletRequest) {
        String expected = xianyuProperties.getIngestKey();
        if (!isValidConfiguredSecret(expected)) {
            return Result.fail("ingest_key_unconfigured");
        }
        if (ingestKey == null || !MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8), ingestKey.getBytes(StandardCharsets.UTF_8))) {
            return Result.fail("ingest_key_invalid");
        }
        String rawBody = body != null ? body : "";
        if (xianyuProperties.isIngestRequireSignature()) {
            String signatureError = verifySignedRequest(expected, timestamp, nonce, signature, agentId, rawBody);
            if (signatureError != null) {
                return Result.fail(signatureError);
            }
        }
        XianyuIngestRequest request;
        try {
            request = rawBody.trim().isEmpty()
                    ? new XianyuIngestRequest()
                    : objectMapper.readValue(rawBody, XianyuIngestRequest.class);
        } catch (Exception e) {
            log.warn("闲鱼入库请求解析失败 agentId={}: {}", safeAudit(agentId), e.getMessage());
            return Result.fail("ingest_body_invalid");
        }
        if (!Boolean.TRUE.equals(request.getAgentPaidConfirmed())) {
            return Result.fail("ingest_realtime_payment_required");
        }
        if (agentId == null || agentId.trim().isEmpty() || agentId.length() > 100) {
            return Result.fail("ingest_agent_id_invalid");
        }
        log.info("闲鱼入库调用 agentId={}, remote={}, orderNo={}, snapshot={}",
                safeAudit(agentId), safeAudit(servletRequest.getRemoteAddr()), safeAudit(request.getOrderNo()),
                Boolean.TRUE.equals(request.getAgentPaidConfirmed()));
        try {
            return Result.ok(xianyuOrderIngestService.ingest(request));
        } catch (RuntimeException e) {
            String errorCode = toIngestErrorCode(e);
            log.warn("闲鱼入库业务拒绝 agentId={}, orderNo={}, errorCode={}, exception={}",
                    safeAudit(agentId), safeAudit(request.getOrderNo()), errorCode,
                    e.getClass().getSimpleName());
            return Result.fail(errorCode);
        }
    }

    private boolean isValidConfiguredSecret(String secret) {
        if (secret == null || secret.trim().isEmpty()) return false;
        boolean production = environment.acceptsProfiles(Profiles.of("prod"));
        if (!production) return true;
        String value = secret.trim();
        String lower = value.toLowerCase();
        long distinctChars = value.chars().distinct().count();
        return value.length() >= 32
                && distinctChars >= 10
                && !lower.contains("change-me")
                && !lower.contains("password")
                && !lower.contains("default")
                && !lower.contains("dji-dev");
    }

    private String verifySignedRequest(String secret, String timestamp, String nonce,
                                       String signature, String agentId, String body) {
        if (timestamp == null || nonce == null || signature == null
                || nonce.trim().isEmpty() || nonce.length() > 100) {
            return "ingest_signature_headers_missing";
        }
        long requestEpoch;
        try {
            requestEpoch = Long.parseLong(timestamp);
        } catch (NumberFormatException e) {
            return "ingest_timestamp_invalid";
        }
        long skew = Math.abs(Instant.now().getEpochSecond() - requestEpoch);
        if (skew > xianyuProperties.getIngestTimestampToleranceSeconds()) {
            return "ingest_request_expired";
        }
        String signed = timestamp + "\n" + nonce + "\n"
                + (agentId != null ? agentId : "") + "\n" + body;
        String expectedSignature;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            expectedSignature = toHex(mac.doFinal(signed.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            log.error("计算闲鱼入库签名失败", e);
            return "ingest_signature_check_failed";
        }
        if (!MessageDigest.isEqual(expectedSignature.getBytes(StandardCharsets.US_ASCII),
                signature.trim().toLowerCase().getBytes(StandardCharsets.US_ASCII))) {
            return "ingest_signature_invalid";
        }
        if (!redisUtil.tryIdempotent("xianyu-ingest:" + nonce.trim(),
                xianyuProperties.getIngestTimestampToleranceSeconds() * 2)) {
            return "ingest_nonce_reused";
        }
        return null;
    }

    private static String toIngestErrorCode(RuntimeException error) {
        String message = error.getMessage() == null ? "" : error.getMessage().trim();
        if (message.matches("[a-z][a-z0-9_]{1,80}")) {
            return message;
        }
        if (message.contains("实时付款事件来源")) return "snapshot_source_invalid";
        if (message.contains("订单号") || message.contains("orderNo")) return "snapshot_order_no_invalid";
        if (message.contains("租期")) return "snapshot_rental_period_invalid";
        if (message.contains("店铺") && message.contains("多个")) return "shop_mapping_ambiguous";
        if (message.contains("店铺") && (message.contains("未匹配") || message.contains("未关联"))) {
            return "shop_mapping_missing";
        }
        if (message.contains("归属") && message.contains("不一致")) return "existing_order_owner_mismatch";
        if (message.contains("牛牛免押") || message.contains("NIUNIU")) {
            return "deposit_platform_unavailable";
        }
        if (message.contains("商户")) return "merchant_unavailable";
        return "ingest_internal_error";
    }

    private static String toHex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) out.append(String.format("%02x", b & 0xff));
        return out.toString();
    }

    private static String safeAudit(String value) {
        if (value == null) return "-";
        return value.replaceAll("[\\r\\n\\t]", "_");
    }
}
