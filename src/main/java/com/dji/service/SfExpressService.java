package com.dji.service;

import cn.hutool.http.HttpUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import com.dji.entity.LogisticsCompany;
import com.dji.repository.LogisticsCompanyRepository;

import javax.xml.bind.DatatypeConverter;
import java.security.MessageDigest;
import java.util.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class SfExpressService {

    private final ObjectMapper objectMapper;
    private final LogisticsCompanyRepository logisticsCompanyRepository;

    @Value("${sf.client-code}")
    private String clientCode;

    @Value("${sf.sandbox-url}")
    private String sandboxUrl;

    @Value("${sf.prod-url}")
    private String prodUrl;

    @Value("${sf.sandbox-checkword}")
    private String sandboxCheckword;

    @Value("${sf.prod-checkword}")
    private String prodCheckword;

    /**
     * 顺丰路由查询需要收寄件手机号尾号校验。固定回退号按业务约定排序。
     */
    static final String DEFAULT_PHONE_STRATEGY = "CUSTOMER";

    /**
     * 根据运单号查询顺丰路由，并按统一的尾号策略回退。
     *
     * <p>查询顺序：1038 -> 9519 -> 订单客户手机号后四位 -> 8586 -> 2164。</p>
     */
    public Map<String, Object> queryRouteWithPhoneFallback(String trackingNumber,
                                                            String customerPhoneLast4,
                                                            boolean sandbox) {
        Map<String, Object> missing = checkCredentials(sandbox);
        if (missing != null) return missing;

        Map<String, Object> lastResult = null;
        for (String phoneLast4 : phoneCandidates(customerPhoneLast4, configuredPhoneStrategy())) {
            Map<String, Object> result = queryRouteByPhone(trackingNumber, phoneLast4, sandbox);
            lastResult = result;
            if (hasRoutes(result)) {
                return result;
            }
        }
        return lastResult != null ? lastResult : errorResult("查询失败: 未提供可用手机号尾号");
    }

    static List<String> phoneCandidates(String customerPhoneLast4) {
        return phoneCandidates(customerPhoneLast4, DEFAULT_PHONE_STRATEGY);
    }

    static List<String> phoneCandidates(String customerPhoneLast4, String strategy) {
        LinkedHashSet<String> candidates = new LinkedHashSet<>();
        String effective = strategy == null || strategy.trim().isEmpty() ? DEFAULT_PHONE_STRATEGY : strategy;
        for (String raw : effective.split("[,，;；\\s]+")) {
            String token = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
            if ("CUSTOMER".equals(token)) {
                if (customerPhoneLast4 != null && customerPhoneLast4.trim().matches("\\d{4}")) {
                    candidates.add(customerPhoneLast4.trim());
                }
            } else if (token.matches("\\d{4}")) {
                candidates.add(token);
            }
        }
        return new ArrayList<>(candidates);
    }

    private String configuredPhoneStrategy() {
        LogisticsCompany company = logisticsCompanyRepository.findByCode("SF");
        return company == null ? DEFAULT_PHONE_STRATEGY : company.getSfPhoneSuffixes();
    }

    private boolean hasRoutes(Map<String, Object> result) {
        return Boolean.TRUE.equals(result.get("success"))
                && result.get("routes") instanceof List
                && !((List<?>) result.get("routes")).isEmpty();
    }

    public Map<String, Object> queryRouteByPhone(String trackingNumber, String last4Phone, boolean sandbox) {
        Map<String, Object> missing = checkCredentials(sandbox);
        if (missing != null) return missing;

        try {
            String timestamp = String.valueOf(System.currentTimeMillis());
            String checkWord = sandbox ? sandboxCheckword : prodCheckword;

            Map<String, Object> requestData = new HashMap<>();
            requestData.put("language", "zh-CN");
            requestData.put("trackingType", 1);
            requestData.put("trackingNumber", Collections.singletonList(trackingNumber));
            requestData.put("checkPhoneNo", last4Phone);
            requestData.put("methodType", 1);

            return callSfApi(requestData, sandbox ? sandboxUrl : prodUrl, checkWord, timestamp,
                    "EXP_RECE_SEARCH_ROUTES");
        } catch (Exception e) {
            return errorResult("查询失败: " + e.getMessage());
        }
    }

    public Map<String, Object> queryRouteByOrderNo(String orderNo, boolean sandbox) {
        Map<String, Object> missing = checkCredentials(sandbox);
        if (missing != null) return missing;

        try {
            String timestamp = String.valueOf(System.currentTimeMillis());
            String checkWord = sandbox ? sandboxCheckword : prodCheckword;

            Map<String, Object> requestData = new HashMap<>();
            requestData.put("language", "zh-CN");
            requestData.put("trackingType", 2);
            requestData.put("trackingNumber", Collections.singletonList(orderNo));
            requestData.put("methodType", 1);

            return callSfApi(requestData, sandbox ? sandboxUrl : prodUrl, checkWord, timestamp,
                    "EXP_RECE_SEARCH_ROUTES");
        } catch (Exception e) {
            return errorResult("查询失败: " + e.getMessage());
        }
    }

    public Map<String, Object> queryRoute(String trackingNumber, String phoneNoLast4,boolean sandbox) {
        Map<String, Object> missing = checkCredentials(sandbox);
        if (missing != null) return missing;

        try {
            String timestamp = String.valueOf(System.currentTimeMillis());
            String checkWord = sandbox ? sandboxCheckword : prodCheckword;

            Map<String, Object> requestData = new HashMap<>();
            requestData.put("language", "zh-CN");
            requestData.put("trackingType", 1);
            requestData.put("checkPhoneNo", phoneNoLast4);
            requestData.put("trackingNumber", Collections.singletonList(trackingNumber));
            requestData.put("methodType", 1);

            return callSfApi(requestData, sandbox ? sandboxUrl : prodUrl, checkWord, timestamp,
                    "EXP_RECE_SEARCH_ROUTES");
        } catch (Exception e) {
            return errorResult("查询失败: " + e.getMessage());
        }
    }

    public Map<String, Object> queryDeliveryTimeAndPrice(String destCity, String destProvince,
                                                         String srcCity, String srcProvince,
                                                         int weight, boolean sandbox) {
        Map<String, Object> missing = checkCredentials(sandbox);
        if (missing != null) return missing;

        try {
            String timestamp = String.valueOf(System.currentTimeMillis());
            String checkWord = sandbox ? sandboxCheckword : prodCheckword;

            Map<String, Object> requestData = new HashMap<>();
            Map<String, String> destAddr = new HashMap<>();
            destAddr.put("province", destProvince);
            destAddr.put("city", destCity);
            requestData.put("destAddress", destAddr);

            Map<String, String> srcAddr = new HashMap<>();
            srcAddr.put("province", srcProvince);
            srcAddr.put("city", srcCity);
            requestData.put("srcAddress", srcAddr);
            requestData.put("weight", weight);
            requestData.put("searchPrice", "1");

            String url = sandbox ? sandboxUrl : prodUrl;
            log.info("顺丰时效价格API请求(msgData) - {}", requestData);

            Map<String, Object> response = callSfApi(requestData, url, checkWord, timestamp,
                    "EXP_RECE_QUERY_DELIVERTM");

            log.info("顺丰时效价格API响应 - {}", response);
            return parseDeliveryResponse(response);
        } catch (Exception e) {
            return errorResult("查询失败: " + e.getMessage());
        }
    }

    // ========== 私有方法 ==========

    private Map<String, Object> callSfApi(Map<String, Object> requestData, String url,
                                          String checkWord, String timestamp,
                                          String serviceCode) throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        String msgData = mapper.writeValueAsString(requestData);
        String requestID = UUID.randomUUID().toString();

        String toVerifyText = msgData + timestamp + checkWord;
        MessageDigest md5 = MessageDigest.getInstance("MD5");
        md5.update(toVerifyText.getBytes("UTF-8"));
        byte[] md = md5.digest();
        String msgDigest = DatatypeConverter.printBase64Binary(md);

        Map<String, Object> params = new HashMap<>();
        params.put("partnerID", clientCode);
        params.put("requestID", requestID);
        params.put("serviceCode", serviceCode);
        params.put("timestamp", timestamp);
        params.put("msgDigest", msgDigest);
        params.put("msgData", msgData);

        log.info("顺丰API请求 - URL: {}, serviceCode: {}", url, serviceCode);

        String response = HttpUtil.createPost(url)
                .header("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8")
                .form(params)
                .timeout(30000)
                .execute()
                .body();

        log.info("顺丰API响应 - {}", response);

        if ("EXP_RECE_QUERY_DELIVERTM".equals(serviceCode)) {
            return parseDeliveryResponseJson(response);
        }
        return parseRouteResponseJson(response);
    }

    private Map<String, Object> parseDeliveryResponseJson(String response) {
        Map<String, Object> result = new HashMap<>();
        try {
            JsonNode root = objectMapper.readTree(response);
            String apiResultCode = root.get("apiResultCode").asText();
            if ("A1000".equals(apiResultCode)) {
                JsonNode dataRoot = objectMapper.readTree(root.get("apiResultData").asText());
                if (dataRoot.get("success").asBoolean()) {
                    JsonNode deliverTmDto = dataRoot.get("msgData").get("deliverTmDto");
                    if (deliverTmDto != null && deliverTmDto.isArray()) {
                        List<Map<String, Object>> products = new ArrayList<>();
                        for (JsonNode product : deliverTmDto) {
                            Map<String, Object> productMap = new HashMap<>();
                            productMap.put("businessType", product.get("businessType").asText());
                            productMap.put("businessTypeDesc", product.get("businessTypeDesc").asText());
                            productMap.put("deliverTime", product.get("deliverTime").asText());
                            productMap.put("searchPrice", product.get("searchPrice").asText());
                            if (product.has("fee") && !product.get("fee").isNull()) {
                                productMap.put("fee", product.get("fee").asText());
                            }
                            products.add(productMap);
                        }
                        result.put("success", true);
                        result.put("products", products);
                        return result;
                    }
                }
            }
            result.put("success", false);
            result.put("message", root.get("apiErrorMsg").asText());
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", "解析响应失败: " + e.getMessage());
        }
        return result;
    }

    private Map<String, Object> parseRouteResponseJson(String response) {
        Map<String, Object> result = new HashMap<>();
        try {
            JsonNode root = objectMapper.readTree(response);
            String apiResultCode = root.get("apiResultCode").asText();
            if ("A1000".equals(apiResultCode)) {
                JsonNode dataRoot = objectMapper.readTree(root.get("apiResultData").asText());
                if (dataRoot.get("success").asBoolean()) {
                    JsonNode routeResps = dataRoot.get("msgData").get("routeResps");
                    if (routeResps != null && routeResps.isArray() && routeResps.size() > 0) {
                        JsonNode firstRoute = routeResps.get(0);
                        if (firstRoute.has("routes")) {
                            List<Map<String, Object>> routes = new ArrayList<>();
                            for (JsonNode route : firstRoute.get("routes")) {
                                Map<String, Object> routeMap = new HashMap<>();
                                routeMap.put("acceptTime", route.get("acceptTime").asText());
                                routeMap.put("acceptAddress", route.has("acceptAddress") ? route.get("acceptAddress").asText() : "");
                                routeMap.put("remark", route.get("remark").asText());
                                routeMap.put("opCode", route.get("opCode").asText());
                                routeMap.put("firstStatusName", route.has("firstStatusName") ? route.get("firstStatusName").asText() : "");
                                routeMap.put("secondaryStatusName", route.has("secondaryStatusName") ? route.get("secondaryStatusName").asText() : "");
                                routes.add(routeMap);
                            }
                            result.put("success", true);
                            result.put("mailNo", firstRoute.get("mailNo").asText());
                            result.put("routes", routes);
                            return result;
                        }
                    }
                }
            }
            result.put("success", false);
            result.put("message", root.get("apiErrorMsg").asText());
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", "解析响应失败: " + e.getMessage());
        }
        return result;
    }

    private Map<String, Object> parseDeliveryResponse(Map<String, Object> response) {
        // 对于直接调用方传入的已解析结构
        return response;
    }

    private Map<String, Object> errorResult(String message) {
        Map<String, Object> result = new HashMap<>();
        result.put("success", false);
        result.put("message", message);
        return result;
    }

    /**
     * 凭据没配就别发请求。
     *
     * <p>顺丰对空 partnerID 一律回 A1001「必传参数不可为空」——这个报错看不出是
     * 本地少配了东西。而且路由查询带手机号尾号回退，一次操作会连打 5 次，
     * 日志里刷 5 条一模一样的 A1001，更难判断。
     *
     * <p>全新部署时 .env 里的 SF_CLIENT_CODE / SF_PROD_CHECKWORD 默认是空的，
     * 这是有意的（不把旧环境凭据带进新系统），所以这个分支一定会被走到。
     *
     * @return 缺凭据时返回错误结果，配置齐全返回 null
     */
    private Map<String, Object> checkCredentials(boolean sandbox) {
        String checkWord = sandbox ? sandboxCheckword : prodCheckword;
        boolean noClient = clientCode == null || clientCode.trim().isEmpty();
        boolean noCheckWord = checkWord == null || checkWord.trim().isEmpty();
        if (!noClient && !noCheckWord) {
            return null;
        }
        String miss = (noClient ? "SF_CLIENT_CODE " : "")
                + (noCheckWord ? (sandbox ? "SF_SANDBOX_CHECKWORD" : "SF_PROD_CHECKWORD") : "");
        log.warn("顺丰凭据未配置，跳过查询。缺少：{}（在服务器 .env 里补上后重启后端）", miss.trim());
        return errorResult("顺丰查询不可用：服务端未配置顺丰凭据（" + miss.trim() + "）");
    }
}
