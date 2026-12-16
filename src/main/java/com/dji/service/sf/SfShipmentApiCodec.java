package com.dji.service.sf;

import com.dji.common.dto.sf.SfAddressDTO;
import com.dji.common.dto.sf.SfShipmentCreateDTO;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

@RequiredArgsConstructor
public class SfShipmentApiCodec {
    private static final DateTimeFormatter SF_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    /** 顺丰公开费用枚举中与运单成本相关的类型；代收货款本金(4/5)不属于寄件成本。 */
    private static final Set<String> KNOWN_COST_FEE_TYPES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "1", "2", "3", "6", "7", "8", "10", "14", "15", "19", "20", "23", "25", "27", "28", "29", "39", "40", "41", "44", "45", "46", "47", "48", "50", "51", "52", "53", "56", "57", "59", "60", "61", "65", "66", "67", "73", "74", "79", "80", "87", "88", "91", "92", "93", "94", "96", "97", "98", "99", "101", "102", "103", "104", "106", "107", "109", "111", "113", "114", "115", "116", "117", "118", "119", "120", "121", "123", "124", "125", "126", "127", "128", "129", "130", "131", "132", "133", "134", "135", "136", "137", "138", "139", "140", "141", "142", "143", "144", "145", "146", "149", "150", "151", "152", "153", "155", "156", "157", "158", "159", "160", "161", "162", "163", "164", "167", "169", "170", "200", "777727", "777728", "777729", "777730", "ES078")));
    private final ObjectMapper objectMapper;

    public String createOrderPayload(String sfOrderId, String rentalOrderNo, SfShipmentCreateDTO dto) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("language", "zh-CN");
        root.put("orderId", sfOrderId);
        root.put("custReferenceNo", rentalOrderNo);
        root.put("payMethod", dto.getPayMethod() == null ? 1 : dto.getPayMethod());
        root.put("expressTypeId", dto.getExpressTypeId() == null ? 2 : dto.getExpressTypeId());
        root.put("parcelQty", 1);
        root.put("isDocall", 1);
        root.put("totalWeight", dto.getWeightKg());
        root.put("cargoDesc", text(dto.getCargoDescription(), "摄影器材"));
        root.put("sendStartTm", dto.getPickupStartTime().format(SF_TIME));
        root.put("pickupAppointEndTime", dto.getPickupEndTime().format(SF_TIME));
        if (hasText(dto.getRemark())) root.put("remark", dto.getRemark().trim());

        ArrayNode cargo = root.putArray("cargoDetails");
        cargo.addObject().put("name", text(dto.getCargoDescription(), "摄影器材")).put("count", 1);
        ArrayNode contacts = root.putArray("contactInfoList");
        contacts.add(contact(dto.getSender(), 1));
        contacts.add(contact(dto.getReceiver(), 2));
        if (dto.getInsuredValue() != null) {
            root.putArray("serviceList").addObject()
                    .put("name", "INSURE").put("value", dto.getInsuredValue().toPlainString());
        }
        return write(root);
    }

    public String waybillFeePayload(String trackingNumber, boolean bySfOrderId) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("trackingType", bySfOrderId ? "1" : "2");
        root.put("trackingNum", trackingNumber);
        return write(root);
    }

    /**
     * 费用查询不能只看网关 HTTP/A1000；必须同时验证业务结果、运单身份、来源订单及付款归属。
     */
    public SfWaybillFeeResult parseWaybillFeeResponse(String response, String expectedWaybill,
                                                       String expectedSfOrderId, boolean senderPaymentConfirmed) {
        try {
            JsonNode root = objectMapper.readTree(response);
            String gatewayCode = root.path("apiResultCode").asText(null);
            if ("A1004".equals(gatewayCode)) {
                return fee(SfWaybillFeeResult.Outcome.PERMISSION_DENIED, null, null, null, null,
                        gatewayCode, text(root.path("apiErrorMsg").asText(null), "顺丰费用查询接口未开通"), response);
            }
            if (!"A1000".equals(gatewayCode)) {
                return fee(SfWaybillFeeResult.Outcome.RETRY, null, null, null, null, gatewayCode,
                        text(root.path("apiErrorMsg").asText(null), "顺丰费用查询网关未成功"), response);
            }
            JsonNode dataNode = root.get("apiResultData");
            JsonNode data = dataNode == null || dataNode.isNull() ? null
                    : dataNode.isTextual() ? objectMapper.readTree(dataNode.asText()) : dataNode;
            if (data == null) return fee(SfWaybillFeeResult.Outcome.RETRY, null, null, null, null,
                    "EMPTY_RESPONSE", "顺丰费用查询未返回业务数据", response);
            String businessCode = data.path("errorCode").asText(null);
            if (!data.path("success").asBoolean(false)) {
                SfWaybillFeeResult.Outcome outcome = "8148".equals(businessCode)
                        ? SfWaybillFeeResult.Outcome.RETRY : SfWaybillFeeResult.Outcome.MANUAL_REVIEW;
                return fee(outcome, null, null, null, null, businessCode,
                        text(data.path("errorMsg").asText(null), "顺丰费用查询未成功"), response);
            }
            JsonNode message = data.path("msgData");
            JsonNode info = message.path("waybillInfo");
            String waybill = info.path("waybillNo").asText(null);
            String sourceOrderId = info.path("orderId").asText(null);
            if (!same(expectedWaybill, waybill)) return fee(SfWaybillFeeResult.Outcome.MANUAL_REVIEW, waybill,
                    sourceOrderId, null, null, "WAYBILL_MISMATCH", "返回运单与待补成本订单不一致", response);
            if (hasText(expectedSfOrderId) && !same(expectedSfOrderId, sourceOrderId)) {
                return fee(SfWaybillFeeResult.Outcome.MANUAL_REVIEW, waybill, sourceOrderId, null, null,
                        "ORDER_ID_MISMATCH", "返回订单号与本系统顺丰请求号不一致", response);
            }
            if (!senderPaymentConfirmed) return fee(SfWaybillFeeResult.Outcome.MANUAL_REVIEW, waybill,
                    sourceOrderId, null, null, "PAYMENT_OWNER_UNCLEAR", "未确认本系统承担此运单费用", response);
            JsonNode feeList = message.path("waybillFeeList");
            if (!feeList.isArray() || feeList.size() == 0) return fee(SfWaybillFeeResult.Outcome.RETRY, waybill,
                    sourceOrderId, null, null, "FEE_NOT_READY", "顺丰尚未生成费用清单", response);
            BigDecimal total = BigDecimal.ZERO;
            for (JsonNode item : feeList) {
                String type = item.path("type").asText(null);
                String paymentType = item.path("paymentTypeCode").asText(null);
                if (!KNOWN_COST_FEE_TYPES.contains(type)) return fee(SfWaybillFeeResult.Outcome.MANUAL_REVIEW,
                        waybill, sourceOrderId, null, write(item), "UNKNOWN_FEE_TYPE", "存在未确认的费用类型", response);
                if (hasText(paymentType) && !"1".equals(paymentType)) return fee(SfWaybillFeeResult.Outcome.MANUAL_REVIEW,
                        waybill, sourceOrderId, null, write(item), "PAYMENT_OWNER_UNCLEAR", "费用付款方不是已确认的寄方", response);
                try { total = total.add(new BigDecimal(item.path("value").asText())); }
                catch (Exception e) { return fee(SfWaybillFeeResult.Outcome.MANUAL_REVIEW, waybill, sourceOrderId,
                        null, write(item), "INVALID_FEE_AMOUNT", "费用金额格式异常", response); }
            }
            if (total.compareTo(BigDecimal.ZERO) < 0) return fee(SfWaybillFeeResult.Outcome.MANUAL_REVIEW,
                    waybill, sourceOrderId, null, write(feeList), "NEGATIVE_TOTAL", "费用合计为负数", response);
            try { total = total.setScale(2, RoundingMode.UNNECESSARY); }
            catch (ArithmeticException e) { return fee(SfWaybillFeeResult.Outcome.MANUAL_REVIEW, waybill,
                    sourceOrderId, null, write(feeList), "FEE_PRECISION_INVALID", "费用金额精度不是分", response); }
            return fee(SfWaybillFeeResult.Outcome.SUCCESS, waybill, sourceOrderId, total, write(feeList),
                    null, null, response);
        } catch (Exception e) {
            return fee(SfWaybillFeeResult.Outcome.RETRY, null, null, null, null, "PARSE_ERROR",
                    "顺丰费用响应解析失败", response);
        }
    }

    private static SfWaybillFeeResult fee(SfWaybillFeeResult.Outcome outcome, String waybill, String orderId,
                                          BigDecimal amount, String detail, String code, String message, String raw) {
        return new SfWaybillFeeResult(outcome, waybill, orderId, amount, detail, code, message, raw);
    }

    public String cancelOrderPayload(String sfOrderId, String waybillNo) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("orderId", sfOrderId);
        root.put("dealType", 2);
        root.put("language", "zh-CN");
        root.putArray("waybillNoInfoList").addObject()
                .put("waybillType", 1).put("waybillNo", waybillNo);
        return write(root);
    }

    public String searchOrderPayload(String sfOrderId, String waybillNo) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("orderId", sfOrderId);
        root.put("searchType", "1");
        root.put("language", "zh-CN");
        if (hasText(waybillNo)) root.put("mainWaybillNo", waybillNo);
        return write(root);
    }

    public SfApiResult parseCreateResponse(String response) {
        Parsed parsed = parse(response);
        if (!parsed.transportSuccess || parsed.data == null) return parsed.failure();
        boolean businessSuccess = parsed.data.path("success").asBoolean(false);
        String code = parsed.data.path("errorCode").asText(null);
        String message = parsed.data.path("errorMsg").asText(null);
        JsonNode msg = parsed.data.path("msgData");
        Integer filter = msg.has("filterResult") ? msg.path("filterResult").asInt() : null;
        String waybill = motherWaybill(msg.path("waybillNoInfoList"));
        if (businessSuccess && hasText(waybill) && Integer.valueOf(2).equals(filter)) {
            return new SfApiResult(SfApiResult.Outcome.SUCCESS, waybill, filter, code, message, false, response);
        }
        if (businessSuccess && Integer.valueOf(1).equals(filter)) {
            return new SfApiResult(SfApiResult.Outcome.PENDING_REVIEW, waybill, filter, code, message, false, response);
        }
        return new SfApiResult(SfApiResult.Outcome.FAILED, waybill, filter, code, message, false, response);
    }

    public SfApiResult parseSearchResponse(String response) {
        return parseCreateResponse(response);
    }

    public SfApiResult parseCancelResponse(String response) {
        Parsed parsed = parse(response);
        if (!parsed.transportSuccess || parsed.data == null) return parsed.failure();
        boolean success = parsed.data.path("success").asBoolean(false);
        String code = parsed.data.path("errorCode").asText(null);
        String message = parsed.data.path("errorMsg").asText(null);
        if (success || "8253".equals(code)) {
            return new SfApiResult(SfApiResult.Outcome.SUCCESS, null, null, code, message,
                    !success, response);
        }
        return new SfApiResult(SfApiResult.Outcome.FAILED, null, null, code, message, false, response);
    }

    private ObjectNode contact(SfAddressDTO value, int type) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("contactType", type);
        node.put("contact", value.getContact().trim());
        node.put("mobile", value.getMobile().trim());
        node.put("country", "CN");
        node.put("province", value.getProvince().trim());
        node.put("city", value.getCity().trim());
        node.put("county", value.getDistrict().trim());
        node.put("address", value.getAddress().trim());
        return node;
    }

    private Parsed parse(String response) {
        try {
            JsonNode root = objectMapper.readTree(response);
            if (!"A1000".equals(root.path("apiResultCode").asText())) {
                return new Parsed(false, null, root.path("apiResultCode").asText(null),
                        root.path("apiErrorMsg").asText("顺丰网关调用失败"), response);
            }
            JsonNode dataNode = root.get("apiResultData");
            JsonNode data = dataNode == null || dataNode.isNull() ? null
                    : dataNode.isTextual() ? objectMapper.readTree(dataNode.asText()) : dataNode;
            return new Parsed(true, data, null, null, response);
        } catch (Exception e) {
            return new Parsed(false, null, "PARSE_ERROR", "顺丰响应解析失败", response);
        }
    }

    private static String motherWaybill(JsonNode list) {
        if (!list.isArray()) return null;
        String first = null;
        for (JsonNode item : list) {
            String no = item.path("waybillNo").asText(null);
            if (first == null) first = no;
            if (item.path("waybillType").asInt() == 1) return no;
        }
        return first;
    }

    private String write(JsonNode node) {
        try {
            return objectMapper.writeValueAsString(node);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("顺丰请求报文生成失败", e);
        }
    }

    private static boolean hasText(String value) { return value != null && !value.trim().isEmpty(); }
    private static boolean same(String left, String right) {
        return hasText(left) && hasText(right) && left.trim().equals(right.trim());
    }
    private static String text(String value, String fallback) { return hasText(value) ? value.trim() : fallback; }

    private static class Parsed {
        final boolean transportSuccess;
        final JsonNode data;
        final String code;
        final String message;
        final String raw;

        Parsed(boolean transportSuccess, JsonNode data, String code, String message, String raw) {
            this.transportSuccess = transportSuccess;
            this.data = data;
            this.code = code;
            this.message = message;
            this.raw = raw;
        }

        SfApiResult failure() {
            return new SfApiResult(SfApiResult.Outcome.UNKNOWN, null, null, code, message, false, raw);
        }
    }
}
