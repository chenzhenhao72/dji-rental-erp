package com.dji.service;

import com.dji.entity.RentalOrder;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationService {

    private final RestTemplate restTemplate;

    @Value("${notification.server-chan.send-key:}")
    private String serverChanKey;

    @Value("${notification.bark.keys:}")
    private String barkKeys;

    @Value("${notification.bark.host:https://api.day.app}")
    private String barkHost;

    /** 通知正文里的后台地址，跟随全局 app.base-url，换域名无需改代码 */
    @Value("${app.base-url}")
    private String siteBaseUrl;

    public void notifyNewOrder(RentalOrder order) {
        String depositType = "CASH".equals(order.getDepositType()) ? "闲鱼押金" : "支付宝免押";

        // Server酱：异步，不阻塞主流程
        if (serverChanKey != null && !serverChanKey.isEmpty()) {
            CompletableFuture.runAsync(() -> notifyByServerChan(order, depositType));
        }

        // Bark：异步，不阻塞主流程
        if (barkKeys != null && !barkKeys.isEmpty()) {
            CompletableFuture.runAsync(() -> notifyByBark(order, depositType));
        }

        if ((serverChanKey == null || serverChanKey.isEmpty()) &&
                (barkKeys == null || barkKeys.isEmpty())) {
            log.warn("Server酱 和 Bark 均未配置，跳过通知");
        }
    }

    private void notifyByServerChan(RentalOrder order, String depositType) {
        String title = "闲鱼有新订单：" + order.getCustomerName();
        String desp = "## 新订单通知\n\n"
                + "| 字段 | 内容 |\n"
                + "|------|------|\n"
                + "| **订单号** | " + order.getOrderNo() + " |\n"
                + "| **客户姓名** | " + order.getCustomerName() + " |\n"
                + "| **手机号** | " + order.getCustomerMobile() + " |\n"
                + "| **设备** | " + order.getEquipmentName() + " |\n"
                + "| **租期** | " + order.getStartDate() + " ~ " + order.getEndDate() + " |\n"
                + "| **天数** | " + order.getRentalDays() + " 天 |\n"
                + "| **总租金** | ¥" + order.getTotalRentalFee() + " |\n"
                + "| **押金方式** | " + depositType + " |\n"
                + "| **押金金额** | ¥" + (order.getDepositAmount() != null ? order.getDepositAmount().toString() : "-") + " |\n"
                + "| **运费** | ¥" + (order.getSendCost() != null ? order.getSendCost().toString() : "0") + " |\n"
                + "| **状态** | 待确认 |\n\n"
                + "---\n\n"
                + "请及时登录后台 [" + siteBaseUrl + "](" + siteBaseUrl + ") 确认订单";

        try {
            String url = "https://sctapi.ftqq.com/" + serverChanKey + ".send";
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            Map<String, String> body = new LinkedHashMap<>();
            body.put("title", title);
            body.put("desp", desp);
            HttpEntity<Map<String, String>> request = new HttpEntity<>(body, headers);
            String resp = restTemplate.postForObject(url, request, String.class);
            log.info("Server酱通知结果: {}", resp);
        } catch (Exception e) {
            log.error("Server酱通知失败", e);
        }
    }

    public void notifyXianyuIngestNeedsAttention(RentalOrder order, boolean needBind, boolean needDates) {
        if (barkKeys == null || barkKeys.isEmpty()) return;
        CompletableFuture.runAsync(() -> {
            StringBuilder body = new StringBuilder();
            body.append("订单号: ").append(order.getOrderNo());
            body.append(" | 租金: ¥").append(order.getTotalRentalFee());
            if (needBind) body.append(" | 待绑设备");
            if (needDates) body.append(" | 待补租期");
            sendBark("闲鱼订单已入库（待完善）", body.toString(), "闲鱼订单", false);
        });
    }

    /** 轨迹显示已签收，提醒运营确认送达（普通消息铃，非强提醒） */
    public void notifyTrackSigned(RentalOrder order) {
        if (barkKeys == null || barkKeys.isEmpty()) return;
        CompletableFuture.runAsync(() -> {
            String title = "物流已签收，请确认送达";
            String body = "订单: " + order.getOrderNo() + "，请登录 ERP 确认送达";
            sendBark(title, body, "物流签收", false);
        });
    }

    /** 去程明确签收并已自动推进送达后的结果通知。 */
    public void notifyTrackAutoDelivered(RentalOrder order) {
        if (barkKeys == null || barkKeys.isEmpty()) return;
        CompletableFuture.runAsync(() -> {
            String title = "物流已签收，订单已自动送达";
            String body = "订单: " + order.getOrderNo() + "，系统已自动更新为已送达";
            sendBark(title, body, "物流签收", false);
        });
    }

    /** 退货轨迹显示已签收，提醒运营验机并完成订单（普通消息铃，非强提醒）。 */
    public void notifyReturnTrackSigned(RentalOrder order) {
        if (barkKeys == null || barkKeys.isEmpty()) return;
        CompletableFuture.runAsync(() -> {
            String title = "退货已签收，请验机完成订单";
            String body = "订单: " + order.getOrderNo() + "，请登录 ERP 验机并完成订单";
            sendBark(title, body, "退货签收", false);
        });
    }

    /**
     * @param strongAlert true=强提醒（minuet + critical + call）；false=普通消息（默认铃、active、无 call）
     */
    private void sendBark(String title, String body, String group, boolean strongAlert) {
        String barkHostClean = barkHost.endsWith("/") ? barkHost.substring(0, barkHost.length() - 1) : barkHost;
        String[] keys = barkKeys.split(",");
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("title", title);
        payload.put("body", body);
        payload.put("group", group);
        if (strongAlert) {
            payload.put("sound", "minuet");
            payload.put("level", "critical");
            payload.put("call", 1);
        } else {
            // 与 Agent 普通消息一致：不强制 sound / call
            payload.put("level", "active");
        }
        payload.put("isArchive", 1);
        HttpEntity<Map<String, Object>> request = new HttpEntity<>(payload, headers);
        for (String key : keys) {
            key = key.trim();
            if (key.isEmpty()) continue;
            try {
                restTemplate.postForObject(barkHostClean + "/" + key, request, String.class);
            } catch (Exception e) {
                log.error("Bark通知失败 [{}]", key, e);
            }
        }
    }

    private void notifyByBark(RentalOrder order, String depositType) {
        String title = "闲鱼新订单：" + order.getCustomerName();
        String body = "客户: " + order.getCustomerName()
                + " | 手机: " + order.getCustomerMobile()
                + " | 设备: " + order.getEquipmentName()
                + " | 租期: " + order.getStartDate() + " ~ " + order.getEndDate()
                + " (" + order.getRentalDays() + "天)"
                + " | 租金: ¥" + order.getTotalRentalFee()
                + " | 押金: " + depositType + " ¥" + (order.getDepositAmount() != null ? order.getDepositAmount().toString() : "-");

        String barkHostClean = barkHost.endsWith("/") ? barkHost.substring(0, barkHost.length() - 1) : barkHost;
        String[] keys = barkKeys.split(",");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("title", title);
        payload.put("body", body);
        payload.put("group", "闲鱼订单");
        payload.put("icon", "https://www.goofish.com/favicon.ico");
        // 普通消息铃（与 Agent 普通消息一致，非强提醒）
        payload.put("level", "active");
        payload.put("isArchive", 1);
        HttpEntity<Map<String, Object>> request = new HttpEntity<>(payload, headers);

        for (String key : keys) {
            key = key.trim();
            if (key.isEmpty()) continue;
            try {
                String url = barkHostClean + "/" + key;
                String resp = restTemplate.postForObject(url, request, String.class);
                log.info("Bark通知结果 [{}]: {}", key, resp);
            } catch (Exception e) {
                log.error("Bark通知失败 [{}]", key, e);
            }
        }
    }
}
