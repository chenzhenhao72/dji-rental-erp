package com.dji.service;

import com.dji.config.XianguanjiaProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 闲管家开放平台 API 客户端。
 *
 * <p><b>2026-08-16 联调确认（官方 OpenAPI 规范，从 Apifox「查询订单列表」接口页面的
 * "生成代码 → OpenAPI Specification" 拿到，权威来源，不再是猜测）：</b></p>
 * <pre>
 * 鉴权三/四个字段全部是 URL 查询参数，不是 Header，也不是塞进 JSON body：
 *   appid       —— query，必填，就是店铺凭据页面显示的 AppKey（注意字段名是全小写 appid，不是 appKey/app_id/AppID）
 *   timestamp   —— query，秒级时间戳，5 分钟内有效
 *   sign        —— query，必填，MD5 签名
 *   seller_id   —— query，仅"商务对接"模式才传，自研/第三方 ERP 对接（我们就是）直接忽略，不要传
 *
 * JSON body 是纯业务参数，不能混入 appid/sign 等鉴权字段，例如：
 *   {"page_size":10,"page_no":1,"order_status":22}
 *
 * 签名算法（来自官方"接入说明"页）：
 *   bodyMd5 = md5(bodyString)   // bodyString 就是上面那个纯业务 JSON 压缩后的字符串，原样参与签名，不用排序
 *   sign = md5(appKey + "," + bodyMd5 + "," + timestamp + "," + appSecret)
 *   // 商务对接模式的变体：md5(appKey + "," + bodyMd5 + "," + timestamp + "," + 商家ID + "," + appSecret)，我们用不到
 * </pre>
 *
 * <p>之前排查过程中走过的弯路（记录一下避免以后重蹈覆辙）：先猜过放 Header，又猜过把
 * appid 塞进 JSON body 里，两次都报同一句 {@code code=100001 msg=缺少AppID}——因为服务端
 * 压根没在这两个地方找 appid，一直在等 URL 查询参数里那个全小写的 {@code appid}。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class XianguanjiaApiClient {

    private static final String ORDER_LIST_PATH = "/api/open/order/list";
    private static final String ORDER_DETAIL_PATH = "/api/open/order/detail";
    private static final String ORDER_SHIP_PATH = "/api/open/order/ship";
    private static final String ORDER_DUMMY_SEND_PATH = "/api/open/trade/logistics/dummy/send";
    private static final String EXPRESS_COMPANIES_PATH = "/api/open/express/companies";

    private final XianguanjiaProperties properties;
    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;

    /** 店铺凭据，调用方（Service 层）负责解密后传入，Client 本身不碰密文/持久化。 */
    public static class Credential {
        public final String appKey;
        public final String appSecret;
        /** 商务对接模式的商家ID；自研/第三方 ERP 对接（我们）通常为空，为空就不传 seller_id 查询参数。 */
        public final String merchantId;

        public Credential(String appKey, String appSecret, String merchantId) {
            this.appKey = appKey;
            this.appSecret = appSecret;
            this.merchantId = merchantId;
        }
    }

    public JsonNode orderList(Credential cred, int pageNo, int pageSize, Integer orderStatus) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("page_size", pageSize);
        body.put("page_no", pageNo);
        if (orderStatus != null) {
            body.put("order_status", orderStatus);
        }
        return post(cred, ORDER_LIST_PATH, body);
    }

    public JsonNode orderDetail(Credential cred, String orderNo) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("order_no", orderNo);
        return post(cred, ORDER_DETAIL_PATH, body);
    }

    /**
     * 去程发货：仓库 → 买家。归还物流走闲鱼官方 lease_info，不是这个接口。
     *
     * <p>2026-08-16 联调确认（OpenAPI Specification）：order_no/waybill_no/express_code/express_name
     * 全部必填，express_code 必须是闲管家"查询快递公司"接口给的正式编码（不能随便填字符串），
     * 传错会报 code=100004 参数错误。调用方（{@link XianguanjiaOrderSyncService}）负责保证这四个字段都有值。</p>
     */
    public JsonNode orderShip(Credential cred, Map<String, Object> shipRequest) {
        return post(cred, ORDER_SHIP_PATH, shipRequest);
    }

    /**
     * 无需物流发货（虚拟发货，仅推进订单状态，不涉及真实运单）。
     *
     * <p>send_way 固定传 1（仅更新订单状态）——2 是"发卡密并更新订单状态"，
     * 卡密场景跟我们的实物相机租赁业务无关，不能传。</p>
     */
    public JsonNode orderDummySend(Credential cred, String orderNo) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("order_no", orderNo);
        body.put("send_way", 1);
        return post(cred, ORDER_DUMMY_SEND_PATH, body);
    }

    /**
     * 查询闲管家支持的快递公司编码表。发货接口的 express_code 必须来自这份表，
     * 不能随便填字符串（2026-08-16 OpenAPI Specification 确认，无请求体参数）。
     */
    public JsonNode listExpressCompanies(Credential cred) {
        return post(cred, EXPRESS_COMPANIES_PATH, new LinkedHashMap<>());
    }

    private JsonNode post(Credential cred, String path, Map<String, Object> body) {
        try {
            // bodyString 是纯业务参数，原样压缩成字符串参与签名，不能混入 appid 等鉴权字段。
            String bodyString = objectMapper.writeValueAsString(body);
            long timestamp = System.currentTimeMillis() / 1000;
            String sign = sign(cred, bodyString, timestamp);

            UriComponentsBuilder uriBuilder = UriComponentsBuilder
                    .fromHttpUrl(properties.getBaseUrl() + path)
                    .queryParam("appid", cred.appKey)
                    .queryParam("timestamp", timestamp)
                    .queryParam("sign", sign);
            if (cred.merchantId != null && !cred.merchantId.trim().isEmpty()) {
                // 商务对接模式才需要；普通自研应用不传这个参数
                uriBuilder.queryParam("seller_id", cred.merchantId.trim());
            }
            String url = uriBuilder.build(true).toUriString();

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<String> entity = new HttpEntity<>(bodyString, headers);
            // 联调阶段先把原始请求/响应打出来，不然报错只有 code+msg 看不出到底哪个字段服务端不认。
            // 等联调彻底稳定了，这两行可以降级成 debug 或者删掉。
            log.info("闲管家请求 url={} body={}", url, bodyString);
            ResponseEntity<String> resp = restTemplate.exchange(url, HttpMethod.POST, entity, String.class);
            log.info("闲管家响应 path={} status={} body={}", path, resp.getStatusCodeValue(), resp.getBody());
            JsonNode json = objectMapper.readTree(resp.getBody());
            int code = json.path("code").asInt(-1);
            if (code != 0) {
                String msg = json.path("msg").asText("闲管家接口返回失败");
                throw new IllegalStateException("闲管家接口调用失败[" + path + "] code=" + code + " msg=" + msg);
            }
            return json.path("data");
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            log.error("闲管家接口调用异常 path={}: {}", path, e.getMessage());
            throw new IllegalStateException("闲管家接口调用异常[" + path + "]: " + e.getMessage(), e);
        }
    }

    /** sign = md5(appKey + "," + md5(bodyString) + "," + timestamp + "," + [商家ID + "," +] appSecret) */
    private String sign(Credential cred, String bodyString, long timestamp) {
        String bodyMd5 = md5Hex(bodyString);
        StringBuilder raw = new StringBuilder();
        raw.append(cred.appKey).append(',').append(bodyMd5).append(',').append(timestamp).append(',');
        if (cred.merchantId != null && !cred.merchantId.trim().isEmpty()) {
            raw.append(cred.merchantId.trim()).append(',');
        }
        raw.append(cred.appSecret);
        return md5Hex(raw.toString());
    }

    private static String md5Hex(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("MD5").digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("MD5 签名计算失败", e);
        }
    }
}
