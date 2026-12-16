package com.dji.service;

import com.dji.config.NiuniuProperties;
import com.dji.common.dto.niuniu.NiuniuQrCodeCreateDTO;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

@Service
@RequiredArgsConstructor
public class NiuniuApiClient {

    private static final String LOGIN_PATH = "/merchant/api/user/login/login";
    private static final String ORDER_LIST_PATH = "/merchant/api/order/orderFree/getOrderFreeList";
    private static final String CREATE_QR_CODE_PATH = "/merchant/api/shop/userGoods/createQrCode";
    private static final String QR_CODE_HISTORY_PATH = "/merchant/api/shop/userGoods/getHistoryGoods";
    private static final String ORDER_STAT_PATH = "/merchant/api/order/orderFree/getOrderFreeStat";
    private static final String ORDER_DETAIL_PATH = "/merchant/api/order/orderFree/detailFreezeOrder";
    private static final String SHARED_RISK_PATH = "/merchant/api/risk/riskUser/getOrderRentingRisk";
    private static final String ORDER_RISK_HISTORY_PATH = "/merchant/api/risk/riskUser/queryOrderRiskList";
    /** 完结（解冻）免押订单，牛牛侧不可逆：完结后不能再发起扣款 */
    private static final String UNFREEZE_ORDER_PATH = "/merchant/api/order/orderFree/handleUnfreezeOrder";

    private final NiuniuProperties properties;
    private final NiuniuAccountConfigService accountConfigService;
    private final RestTemplate restTemplate;

    private final java.util.concurrent.ConcurrentHashMap<Long, TokenState> tokens = new java.util.concurrent.ConcurrentHashMap<>();
    private final Object environmentTokenKey = new Object();
    private volatile TokenState environmentToken;


    public JsonNode getOrderPage(int current, int size) {
        UriComponentsBuilder builder = UriComponentsBuilder
                .fromHttpUrl(properties.getBaseUrl() + ORDER_LIST_PATH)
                .queryParam("current", current)
                .queryParam("size", size);
        return executeAuthenticated(null, builder.toUriString(), HttpMethod.GET, null, true);
    }

    public JsonNode getOrderPage(Long accountId, int current, int size) {
        if (accountId == null) return getOrderPage(current, size);
        UriComponentsBuilder builder = UriComponentsBuilder
                .fromHttpUrl(properties.getBaseUrl() + ORDER_LIST_PATH)
                .queryParam("current", current)
                .queryParam("size", size);
        return executeAuthenticated(accountId, builder.toUriString(), HttpMethod.GET, null, true);
    }

    /**
     * Confirms authentication before a non-idempotent request is submitted.
     * A failure here is known not to have created a remote QR code.
     */
    public void ensureAuthenticated() { getToken(null); }

    public void ensureAuthenticated(Long accountId) { if (accountId == null) ensureAuthenticated(); else getToken(accountId); }

    public void testCredentials(NiuniuAccountConfigService.Credentials credentials) {
        login(credentials);
    }

    public void credentialsChanged() { invalidateToken(null); }

    public void credentialsChanged(Long accountId) { invalidateToken(accountId); }

    public JsonNode createQrCode(NiuniuQrCodeCreateDTO dto) {
        UriComponentsBuilder builder = qrCodeBuilder(dto);
        return executeAuthenticated(null, builder.build(false).toUriString(), HttpMethod.POST, null, false);
    }

    public JsonNode createQrCode(Long accountId, NiuniuQrCodeCreateDTO dto) {
        if (accountId == null) return createQrCode(dto);
        UriComponentsBuilder builder = qrCodeBuilder(dto);
        // Creating a QR code has an external side effect. Never replay it after an
        // authentication-shaped response because the first request may have succeeded.
        return executeAuthenticated(accountId, builder.build(false).toUriString(), HttpMethod.POST, null, false);
    }

    private UriComponentsBuilder qrCodeBuilder(NiuniuQrCodeCreateDTO dto) {
        UriComponentsBuilder builder = UriComponentsBuilder
                .fromHttpUrl(properties.getBaseUrl() + CREATE_QR_CODE_PATH)
                .queryParam("goods_type", dto.getGoodsType())
                .queryParam("qr_mode", dto.getQrMode())
                .queryParam("effective_minute", dto.getEffectiveMinute())
                .queryParam("amount", dto.getAmount().toPlainString())
                .queryParam("total_rent_price", dto.getTotalRentPrice().toPlainString())
                .queryParam("daterange[]", dto.getRentStartTime())
                .queryParam("daterange[]", dto.getRentEndTime())
                .queryParam("day", dto.getDay())
                .queryParam("order_title", dto.getOrderTitle().trim());
        return builder;
    }

    public JsonNode getQrCodeHistory() { return getQrCodeHistory(null); }

    public JsonNode getQrCodeHistory(Long accountId) { return executeAuthenticated(accountId, properties.getBaseUrl() + QR_CODE_HISTORY_PATH, HttpMethod.POST, null, true); }

    public JsonNode getOrderStat() { return getOrderStat(null); }

    public JsonNode getOrderStat(Long accountId) { return executeAuthenticated(accountId, properties.getBaseUrl() + ORDER_STAT_PATH, HttpMethod.POST, null, true); }

    public JsonNode getOrderDetail(String externalId) { return getOrderDetail(null, externalId); }
    public JsonNode getOrderDetail(Long accountId, String externalId) { return executeWithId(accountId, ORDER_DETAIL_PATH, HttpMethod.POST, externalId); }

    public JsonNode getSharedRisk(String externalId) { return getSharedRisk(null, externalId); }
    public JsonNode getSharedRisk(Long accountId, String externalId) { return executeWithId(accountId, SHARED_RISK_PATH, HttpMethod.GET, externalId); }

    public JsonNode getOrderRiskHistory(String externalId) { return getOrderRiskHistory(null, externalId); }
    public JsonNode getOrderRiskHistory(Long accountId, String externalId) { return executeWithId(accountId, ORDER_RISK_HISTORY_PATH, HttpMethod.GET, externalId); }

    /**
     * 完结（解冻）免押订单。
     * <p>牛牛侧不可逆，且不做重试——超时不代表失败，重试可能造成重复操作，
     * 由调用方提示人工去牛牛后台核对。</p>
     */
    public JsonNode unfreezeOrder(String externalId) { return unfreezeOrder(null, externalId); }
    /** Non-idempotent completion is never replayed after an authentication failure. */
    public JsonNode unfreezeOrder(Long accountId, String externalId) {
        String url = UriComponentsBuilder.fromHttpUrl(properties.getBaseUrl() + UNFREEZE_ORDER_PATH)
                .queryParam("id", externalId).toUriString();
        return executeAuthenticated(accountId, url, HttpMethod.POST, null, false);
    }

    private JsonNode executeWithId(Long accountId, String path, HttpMethod method, String externalId) {
        String url = UriComponentsBuilder.fromHttpUrl(properties.getBaseUrl() + path)
                .queryParam("id", externalId)
                .toUriString();
        return executeAuthenticated(accountId, url, method, null, true);
    }

    private JsonNode executeAuthenticated(Long accountId, String url, HttpMethod method, Object body, boolean retryAuth) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("merToken", getToken(accountId));
        ResponseEntity<JsonNode> response = restTemplate.exchange(
                url, method, new HttpEntity<>(body, headers), JsonNode.class);
        JsonNode responseBody = response.getBody();
        if (isSuccess(responseBody)) {
            return responseBody.path("data");
        }
        if (retryAuth && isAuthenticationFailure(responseBody)) {
            invalidateToken(accountId);
            return executeAuthenticated(accountId, url, method, body, false);
        }
        throw new IllegalStateException(remoteError(responseBody, "牛牛免押接口请求失败"));
    }

    private String getToken(Long accountId) {
        // Check persisted enabled/delete state and version on every use so a token
        // cached by another application node is invalid immediately after mutation.
        long version = -1L;
        if (accountId != null) {
            com.dji.entity.NiuniuAccountConfig account = accountConfigService.requireEnabled(accountId);
            version = account.getTokenVersion() == null ? 0L : account.getTokenVersion();
        }
        TokenState state = accountId == null ? environmentState() : tokens.computeIfAbsent(accountId, ignored -> new TokenState());
        if (accountId != null && state.version != version) { state.token=null; state.expiresAt=0; state.version=version; }
        if (StringUtils.hasText(state.token) && System.currentTimeMillis() < state.expiresAt) return state.token;
        synchronized (state) {
            if (accountId != null && state.version != version) { state.token=null; state.expiresAt=0; state.version=version; }
            if (StringUtils.hasText(state.token) && System.currentTimeMillis() < state.expiresAt) return state.token;
            JsonNode body = login(accountId == null ? accountConfigService.requireCredentials() : accountConfigService.requireCredentials(accountId));
            state.token = body.path("token").asText();
            long expiresIn = body.path("expires_in").asLong(3600L);
            state.expiresAt = System.currentTimeMillis() + Math.max(60L, expiresIn - 60L) * 1000L;
            return state.token;
        }
    }
    private TokenState environmentState() { if (environmentToken == null) synchronized (environmentTokenKey) { if (environmentToken == null) environmentToken = new TokenState(); } return environmentToken; }
    private void invalidateToken(Long accountId) { if (accountId == null) { TokenState s=environmentToken; if(s!=null){s.token=null;s.expiresAt=0;} } else { TokenState s=tokens.get(accountId); if(s!=null){s.token=null;s.expiresAt=0;} } }
    private static final class TokenState { private volatile String token; private volatile long expiresAt; private volatile long version = Long.MIN_VALUE; }

    private JsonNode login(NiuniuAccountConfigService.Credentials credentials) {
        LoginRequest request = new LoginRequest(credentials.getUsername(), credentials.getPassword());
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        JsonNode body = restTemplate.postForObject(properties.getBaseUrl() + LOGIN_PATH,
                new HttpEntity<>(request, headers), JsonNode.class);
        if (!isSuccess(body) || !StringUtils.hasText(body.path("data").path("token").asText())) {
            throw new IllegalStateException(remoteError(body, "牛牛免押登录失败"));
        }
        return body.path("data");
    }

    private boolean isSuccess(JsonNode body) {
        return body != null && body.path("code").asInt(-1) == 200;
    }

    private boolean isAuthenticationFailure(JsonNode body) {
        if (body == null) return false;
        int code = body.path("code").asInt(-1);
        String message = remoteError(body, "").toLowerCase();
        return code == 401 || message.contains("token") || message.contains("login") || message.contains("登录");
    }

    private String remoteError(JsonNode body, String fallback) {
        if (body == null) return fallback;
        String message = body.path("msg").asText();
        if (!StringUtils.hasText(message)) message = body.path("message").asText();
        return StringUtils.hasText(message) ? message : fallback;
    }

    private static final class LoginRequest {
        private final String userName;
        private final String password;

        private LoginRequest(String userName, String password) {
            this.userName = userName;
            this.password = password;
        }

        @JsonProperty("user_name")
        public String getUserName() {
            return userName;
        }

        @JsonProperty("password")
        public String getPassword() {
            return password;
        }

        @Override
        public String toString() {
            return "NiuniuLoginRequest{userName='***', password='***'}";
        }
    }
}
