package com.dji.service;

import com.dji.common.dto.xianyu.XianyuOrderListRequest;
import com.dji.common.dto.xianyu.XianyuOrderListResponse;
import com.dji.config.XianyuProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

@Slf4j
@Service
public class XianyuApiService {

    private static final String DOMAIN = "https://open.goofish.pro";

    private final XianyuProperties xianyuProperties;
    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;

    public XianyuApiService(XianyuProperties xianyuProperties, RestTemplate restTemplate,
                            @Qualifier("xianyuObjectMapper") ObjectMapper objectMapper) {
        this.xianyuProperties = xianyuProperties;
        this.restTemplate = restTemplate;
        this.objectMapper = objectMapper;
    }

    public XianyuOrderListResponse queryOrderList(XianyuOrderListRequest request) {
        long timestamp = System.currentTimeMillis() / 1000L;
        String jsonBody;
        try {
            jsonBody = objectMapper.writeValueAsString(request);
        } catch (Exception e) {
            throw new RuntimeException("序列化请求体失败", e);
        }

        String sign = genSign(timestamp, jsonBody);
        String url = DOMAIN + "/api/open/order/list" +
                "?appid=" + xianyuProperties.getAppKey() +
                "&timestamp=" + timestamp +
                "&sign=" + sign;

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setAccept(java.util.Collections.singletonList(MediaType.APPLICATION_JSON));
        HttpEntity<String> entity = new HttpEntity<>(jsonBody, headers);

        log.info("查询闲鱼订单列表: pageNo={}, pageSize={}", request.getPageNo(), request.getPageSize());

        ResponseEntity<XianyuOrderListResponse> response = restTemplate.exchange(
                url, HttpMethod.POST, entity, XianyuOrderListResponse.class);

        XianyuOrderListResponse body = response.getBody();
        if (body == null) {
            throw new RuntimeException("闲鱼API返回为空");
        }
        if (body.getCode() != null && body.getCode() != 0) {
            log.warn("闲鱼API返回异常: code={}, msg={}", body.getCode(), body.getMsg());
        }

        return body;
    }

    String genSign(long timestamp, String jsonStr) {
        String md5Body = md5(jsonStr);
        String data = xianyuProperties.getAppKey() + "," + md5Body + "," + timestamp + "," + xianyuProperties.getAppSecret();
        return md5(data);
    }

    private static String md5(String str) {
        StringBuilder result = new StringBuilder();
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(str.getBytes(StandardCharsets.UTF_8));
            for (byte b : digest) {
                result.append(String.format("%02x", b & 0xff));
            }
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException(e);
        }
        return result.toString();
    }
}
