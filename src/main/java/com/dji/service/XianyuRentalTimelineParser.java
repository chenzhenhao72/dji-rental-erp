package com.dji.service;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

/** Exact-order rental evidence only; lifecycle/return nodes are not rental dates. */
final class XianyuRentalTimelineParser {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    static final class Period {
        final LocalDate start, end;
        final int days;
        Period(LocalDate start, LocalDate end) {
            if (end.isBefore(start)) throw new IllegalArgumentException("reversed_timeline");
            this.start=start; this.end=end;
            this.days=Math.toIntExact(ChronoUnit.DAYS.between(start,end)+1);
        }
        String text() { return "租期"+days+"天 · "+start+"至"+end; }
    }

    static Period parse(JsonNode data, String requestedOrder) {
        if (data == null || !data.isObject()) throw new IllegalArgumentException("missing_web_detail");
        if (data.path("seller").isBoolean() && !data.path("seller").asBoolean())
            throw new IllegalArgumentException("buyer_side_detail");
        boolean identified=false;
        String direct=scalar(data.path("orderId"));
        if (!direct.isEmpty()) { requireOrder(direct,requestedOrder); identified=true; }
        JsonNode components=data.path("components");
        for (JsonNode component:components) {
            if (!"orderInfoVO".equals(component.path("render").asText())) continue;
            for (JsonNode field:component.path("data").path("orderInfoList")) {
                if ("订单编号".equals(field.path("title").asText())) {
                    requireOrder(scalar(field.path("value")),requestedOrder); identified=true;
                }
            }
        }
        if (!identified) throw new IllegalArgumentException("missing_order_identity");
        Period result=null;
        for (JsonNode component:components) {
            String render=component.path("render").asText("");
            if (!render.contains("leasing-timeline") && !render.contains("timeLine")) continue;
            Long start=null,end=null;
            for (JsonNode node:component.path("data").path("timeLineNodeList")) {
                String label=node.path("nodeText").asText("").trim();
                if (!"租期开始".equals(label) && !"租期结束".equals(label)) continue;
                String raw=scalar(node.path("timeStamp"));
                if (!raw.matches("[0-9]{13}")) throw new IllegalArgumentException("invalid_timeline_timestamp");
                long timestamp=Long.parseLong(raw);
                Long old="租期开始".equals(label) ? start : end;
                if (old != null && old.longValue()!=timestamp) throw new IllegalArgumentException("conflicting_timeline");
                if ("租期开始".equals(label)) start=timestamp; else end=timestamp;
            }
            if (start == null || end == null) continue;
            if (end < start) throw new IllegalArgumentException("reversed_timeline");
            Period next=new Period(Instant.ofEpochMilli(start).atZone(ZONE).toLocalDate(),
                    Instant.ofEpochMilli(end).atZone(ZONE).toLocalDate());
            if (result != null && (!result.start.equals(next.start) || !result.end.equals(next.end)))
                throw new IllegalArgumentException("conflicting_timeline");
            result=next;
        }
        return result;
    }

    private static void requireOrder(String actual,String expected) {
        if (!expected.equals(actual)) throw new IllegalArgumentException("order_identity_mismatch");
    }
    private static String scalar(JsonNode node) {
        return node.isTextual() || node.isIntegralNumber() ? node.asText("").trim() : "";
    }
}
