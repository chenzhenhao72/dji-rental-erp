package com.dji.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class JdPlaywrightService {

    private final JdPlaywrightClient playwrightClient;
    private final JdLogisticsService jdLogisticsService;

    public Map<String, Object> startSession(String trackingNo, Long orderId) {
        Map<String, Object> pw = playwrightClient.startSession(trackingNo);
        if (!Boolean.TRUE.equals(pw.get("success"))) {
            return pw;
        }
        String sessionId = (String) pw.get("sessionId");

        Map<String, Object> result = new HashMap<>();
        result.put("success", true);
        result.put("sessionId", sessionId);
        result.put("trackingNo", trackingNo);
        result.put("orderId", orderId);
        result.put("needsCaptcha", true);
        result.put("pendingCaptcha", Boolean.TRUE.equals(pw.get("pendingCaptcha")));
        return result;
    }

    public Map<String, Object> refreshCaptcha(String sessionId) {
        return playwrightClient.refreshSession(sessionId);
    }

    public Map<String, Object> getCaptcha(String sessionId) {
        return playwrightClient.getCaptcha(sessionId);
    }

    public Map<String, Object> verify(String sessionId, int offsetX, java.util.List<Map<String, Object>> clicks, boolean submit) {
        Map<String, Object> body = new HashMap<>();
        if (clicks != null && !clicks.isEmpty()) {
            body.put("clicks", clicks);
            body.put("submit", submit);
        } else {
            body.put("offsetX", offsetX);
        }
        return playwrightClient.postVerify(sessionId, body);
    }

    public Map<String, Object> fetchAndImport(String sessionId, Long orderId) {
        Map<String, Object> pw = playwrightClient.getResult(sessionId);
        if (!Boolean.TRUE.equals(pw.get("success"))) {
            return pw;
        }
        String trackJson = (String) pw.get("trackJson");
        String trackingNo = (String) pw.get("trackingNo");
        JdLogisticsService.ImportResult imported = jdLogisticsService.importTraceFromJson(
                trackJson, orderId, trackingNo);
        playwrightClient.closeSession(sessionId);
        if (!imported.success) {
            Map<String, Object> err = new HashMap<>();
            err.put("success", false);
            err.put("message", imported.message);
            return err;
        }
        return jdLogisticsService.queryLocalTracks(imported.trackingNo);
    }

    public void closeSession(String sessionId) {
        playwrightClient.closeSession(sessionId);
    }

    public boolean isPlaywrightAvailable() {
        return playwrightClient.isHealthy();
    }

    public Map<String, Object> getPlaywrightHealth() {
        return playwrightClient.getHealth();
    }
}
