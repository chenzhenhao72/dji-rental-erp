package com.dji.service;

import cn.hutool.http.HttpRequest;
import cn.hutool.http.HttpResponse;
import cn.hutool.http.HttpUtil;
import com.dji.config.JdProperties;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
public class JdPlaywrightClient {

    private final JdProperties jdProperties;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public Map<String, Object> startSession(String trackingNo) {
        Map<String, Object> body = new HashMap<>();
        body.put("trackingNo", trackingNo);
        return post("/sessions", body);
    }

    public Map<String, Object> getCaptcha(String sessionId) {
        return get("/sessions/" + sessionId + "/captcha");
    }

    public Map<String, Object> refreshSession(String sessionId) {
        return post("/sessions/" + sessionId + "/refresh", new HashMap<>());
    }

    public Map<String, Object> verify(String sessionId, int offsetX) {
        Map<String, Object> body = new HashMap<>();
        body.put("offsetX", offsetX);
        return postVerify(sessionId, body);
    }

    public Map<String, Object> postVerify(String sessionId, Map<String, Object> body) {
        return post("/sessions/" + sessionId + "/verify", body);
    }

    public Map<String, Object> getResult(String sessionId) {
        return get("/sessions/" + sessionId + "/result");
    }

    public void closeSession(String sessionId) {
        try {
            HttpRequest.delete(baseUrl() + "/sessions/" + sessionId)
                    .timeout(5000)
                    .execute();
        } catch (Exception e) {
            log.debug("close playwright session failed: {}", e.getMessage());
        }
    }

    public boolean isHealthy() {
        try {
            Map<String, Object> resp = get("/health");
            return Boolean.TRUE.equals(resp.get("ok"));
        } catch (Exception e) {
            return false;
        }
    }

    public Map<String, Object> getHealth() {
        return get("/health");
    }

    private String baseUrl() {
        String url = jdProperties.getPlaywrightUrl();
        if (url == null || url.isEmpty()) {
            url = "http://127.0.0.1:3001";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> get(String path) {
        try {
            String resp = HttpUtil.get(baseUrl() + path, 60000);
            return objectMapper.readValue(resp, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            log.error("Playwright GET {} failed: {}", path, e.getMessage());
            Map<String, Object> err = new HashMap<>();
            err.put("success", false);
            err.put("message", "Playwright 服务不可用: " + e.getMessage());
            return err;
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> post(String path, Map<String, Object> body) {
        try {
            HttpResponse response = HttpRequest.post(baseUrl() + path)
                    .body(objectMapper.writeValueAsString(body))
                    .contentType("application/json")
                    .timeout(120000)
                    .execute();
            return objectMapper.readValue(response.body(), new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            log.error("Playwright POST {} failed: {}", path, e.getMessage());
            Map<String, Object> err = new HashMap<>();
            err.put("success", false);
            err.put("message", "Playwright 服务不可用: " + e.getMessage());
            return err;
        }
    }
}
