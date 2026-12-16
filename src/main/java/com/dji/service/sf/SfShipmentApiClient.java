package com.dji.service.sf;

import cn.hutool.http.HttpResponse;
import cn.hutool.http.HttpUtil;
import com.dji.entity.SfShipment;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.xml.bind.DatatypeConverter;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Service
public class SfShipmentApiClient {
    private final SfShipmentApiCodec codec;

    @Value("${sf.client-code:}") private String clientCode;
    @Value("${sf.sandbox-url:https://sfapi-sbox.sf-express.com/std/service}") private String sandboxUrl;
    @Value("${sf.prod-url:https://bspgw.sf-express.com/std/service}") private String prodUrl;
    @Value("${sf.sandbox-checkword:}") private String sandboxCheckword;
    @Value("${sf.prod-checkword:}") private String prodCheckword;

    public SfShipmentApiClient(ObjectMapper objectMapper) {
        this.codec = new SfShipmentApiCodec(objectMapper);
    }

    public SfApiResult create(SfShipment shipment, boolean sandbox) {
        String raw = call("EXP_RECE_CREATE_ORDER", shipment.getRequestPayloadJson(), sandbox);
        return codec.parseCreateResponse(raw);
    }

    public SfApiResult search(SfShipment shipment, boolean sandbox) {
        String raw = call("EXP_RECE_SEARCH_ORDER_RESP",
                codec.searchOrderPayload(shipment.getSfOrderId(), shipment.getWaybillNo()), sandbox);
        return codec.parseSearchResponse(raw);
    }

    public SfApiResult cancel(SfShipment shipment, boolean sandbox) {
        String raw = call("EXP_RECE_UPDATE_ORDER",
                codec.cancelOrderPayload(shipment.getSfOrderId(), shipment.getWaybillNo()), sandbox);
        return codec.parseCancelResponse(raw);
    }

    public SfWaybillFeeResult queryWaybillFee(String identifier, boolean bySfOrderId, String expectedWaybill,
                                               String expectedSfOrderId, boolean senderPaymentConfirmed, boolean sandbox) {
        String raw = call("EXP_RECE_QUERY_SFWAYBILL", codec.waybillFeePayload(identifier, bySfOrderId), sandbox);
        return codec.parseWaybillFeeResponse(raw, expectedWaybill, expectedSfOrderId, senderPaymentConfirmed);
    }

    String call(String serviceCode, String msgData, boolean sandbox) {
        String checkword = sandbox ? sandboxCheckword : prodCheckword;
        if (!hasText(clientCode) || !hasText(checkword)) {
            throw new IllegalStateException("顺丰寄件凭据未配置完整");
        }
        String requestId = UUID.randomUUID().toString();
        String timestamp = String.valueOf(System.currentTimeMillis());
        try {
            MessageDigest md5 = MessageDigest.getInstance("MD5");
            String digest = DatatypeConverter.printBase64Binary(
                    md5.digest((msgData + timestamp + checkword).getBytes(StandardCharsets.UTF_8)));
            Map<String, Object> form = new LinkedHashMap<>();
            form.put("partnerID", clientCode.trim());
            form.put("requestID", requestId);
            form.put("serviceCode", serviceCode);
            form.put("timestamp", timestamp);
            form.put("msgDigest", digest);
            form.put("msgData", msgData);
            log.info("顺丰寄件API调用开始: serviceCode={}, requestId={}", serviceCode, requestId);
            try (HttpResponse response = HttpUtil.createPost(sandbox ? sandboxUrl : prodUrl)
                    .header("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8")
                    .form(form).timeout(30000).execute()) {
                if (response.getStatus() < 200 || response.getStatus() >= 300) {
                    throw new SfApiTransportException("顺丰网关HTTP状态异常: " + response.getStatus());
                }
                String body = response.body();
                log.info("顺丰寄件API调用完成: serviceCode={}, requestId={}, httpStatus={}",
                        serviceCode, requestId, response.getStatus());
                return body;
            }
        } catch (SfApiTransportException e) {
            throw e;
        } catch (Exception e) {
            log.warn("顺丰寄件API调用结果未知: serviceCode={}, requestId={}, type={}",
                    serviceCode, requestId, e.getClass().getSimpleName());
            throw new SfApiTransportException("顺丰寄件接口通信失败，结果待核实", e);
        }
    }

    private static boolean hasText(String value) { return value != null && !value.trim().isEmpty(); }
}
