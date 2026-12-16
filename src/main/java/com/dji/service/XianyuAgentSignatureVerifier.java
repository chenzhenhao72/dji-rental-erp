package com.dji.service;

import com.dji.common.util.RedisUtil;
import com.dji.config.XianyuProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;

/** Shared HMAC verifier for Agent-to-ERP requests that carry no ERP user session. */
@Service
@RequiredArgsConstructor
public class XianyuAgentSignatureVerifier {
    private final XianyuProperties properties;
    private final RedisUtil redisUtil;
    private final Environment environment;

    public String verify(String ingestKey, String timestamp, String nonce,
                         String signature, String agentId, String body) {
        String expected = properties.getIngestKey();
        if (!isValidConfiguredSecret(expected)) return "未配置有效的 xianyu.ingest-key";
        if (ingestKey == null || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                ingestKey.getBytes(StandardCharsets.UTF_8))) return "入库密钥无效";
        if (!properties.isIngestRequireSignature()) return null;
        if (timestamp == null || nonce == null || signature == null || agentId == null
                || nonce.trim().isEmpty() || nonce.length() > 100 || agentId.trim().isEmpty() || agentId.length() > 100) {
            return "缺少入库签名头";
        }
        long epoch;
        try {
            epoch = Long.parseLong(timestamp);
        } catch (NumberFormatException e) {
            return "入库时间戳无效";
        }
        long tolerance = properties.getIngestTimestampToleranceSeconds();
        if (Math.abs(Instant.now().getEpochSecond() - epoch) > tolerance) return "入库请求已过期";
        String expectedSignature;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(expected.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            expectedSignature = toHex(mac.doFinal((timestamp + "\n" + nonce + "\n" + agentId + "\n"
                    + (body == null ? "" : body)).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return "入库签名校验失败";
        }
        if (!MessageDigest.isEqual(expectedSignature.getBytes(StandardCharsets.US_ASCII),
                signature.trim().toLowerCase().getBytes(StandardCharsets.US_ASCII))) {
            return "入库签名无效";
        }
        if (!redisUtil.tryIdempotent("xianyu-seller-session-refresh:" + nonce.trim(), tolerance * 2)) {
            return "Cookie 续签请求 nonce 已使用";
        }
        return null;
    }

    public String verifySellerSessionRefresh(String key, String timestamp, String nonce,
                                             String signature, String agentId, String body) {
        String expected = properties.getSellerSessionRefreshKey();
        if (!isValidConfiguredSecret(expected)) return "未配置有效的卖家续签密钥";
        return verifyWithSecret(expected, key, timestamp, nonce, signature, agentId, body,
                "xianyu-seller-session-refresh:", "Cookie 续签请求 nonce 已使用");
    }

    /** Verify candidate reconciliation with the ingest secret but a separate replay namespace. */
    public String verifyReconcile(String key, String timestamp, String nonce,
                                  String signature, String agentId, String body) {
        String expected = properties.getIngestKey();
        if (!isValidConfiguredSecret(expected)) return "未配置有效的 xianyu.ingest-key";
        return verifyWithSecret(expected, key, timestamp, nonce, signature, agentId, body,
                "xianyu-reconcile:", "对账请求 nonce 已使用");
    }

    /** This exact-order endpoint always requires a signed request and a dedicated nonce namespace. */
    public String verifyPayment(String key, String timestamp, String nonce,
                                String signature, String agentId, String body) {
        if (!properties.isIngestRequireSignature()) return "payment_signature_required";
        String expected = properties.getIngestKey();
        if (!isValidConfiguredSecret(expected)) return "payment_key_unavailable";
        return verifyWithSecret(expected, key, timestamp, nonce, signature, agentId, body,
                "xianyu-payment-verify:", "payment_nonce_reused");
    }

    /** Full exclusion snapshots must always be authenticated and replay-protected. */
    public String verifyOrderExclusions(String key, String timestamp, String nonce,
                                        String signature, String agentId, String body) {
        if (!properties.isIngestRequireSignature()) return "order_exclusion_signature_required";
        String expected = properties.getIngestKey();
        if (!isValidConfiguredSecret(expected)) return "order_exclusion_key_unavailable";
        return verifyWithSecret(expected, key, timestamp, nonce, signature, agentId, body,
                "xianyu-order-exclusions:", "order_exclusion_nonce_reused");
    }

    private String verifyWithSecret(String expected, String ingestKey, String timestamp, String nonce,
                                    String signature, String agentId, String body, String noncePrefix,
                                    String replayError) {
        if (ingestKey == null || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), ingestKey.getBytes(StandardCharsets.UTF_8))) return "入库密钥无效";
        if (!properties.isIngestRequireSignature()) return null;
        if (timestamp == null || nonce == null || signature == null || agentId == null || nonce.trim().isEmpty() || nonce.length() > 100 || agentId.trim().isEmpty() || agentId.length() > 100) return "缺少入库签名头";
        long epoch; try { epoch = Long.parseLong(timestamp); } catch (NumberFormatException e) { return "入库时间戳无效"; }
        long tolerance = properties.getIngestTimestampToleranceSeconds(); if (Math.abs(Instant.now().getEpochSecond() - epoch) > tolerance) return "入库请求已过期";
        try { Mac mac = Mac.getInstance("HmacSHA256"); mac.init(new SecretKeySpec(expected.getBytes(StandardCharsets.UTF_8), "HmacSHA256")); String expectedSignature = toHex(mac.doFinal((timestamp + "\n" + nonce + "\n" + agentId + "\n" + (body == null ? "" : body)).getBytes(StandardCharsets.UTF_8))); if (!MessageDigest.isEqual(expectedSignature.getBytes(StandardCharsets.US_ASCII), signature.trim().toLowerCase().getBytes(StandardCharsets.US_ASCII))) return "入库签名无效"; } catch (Exception e) { return "入库签名校验失败"; }
        return redisUtil.tryIdempotent(noncePrefix + nonce.trim(), tolerance * 2) ? null : replayError;
    }

    private boolean isValidConfiguredSecret(String secret) {
        if (secret == null || secret.trim().isEmpty()) return false;
        if (!environment.acceptsProfiles(Profiles.of("prod"))) return true;
        String value = secret.trim();
        String lower = value.toLowerCase();
        return value.length() >= 32 && value.chars().distinct().count() >= 10
                && !lower.contains("change-me") && !lower.contains("password")
                && !lower.contains("default") && !lower.contains("dji-dev");
    }

    private static String toHex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) out.append(String.format("%02x", b & 0xff));
        return out.toString();
    }
}
