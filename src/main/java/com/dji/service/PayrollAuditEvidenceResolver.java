package com.dji.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.*;

/** Payroll evidence is narrower than an operation log: a request is not a committed transition. */
public final class PayrollAuditEvidenceResolver {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final LocalDateTime POLICY_START = LocalDateTime.of(2026, 10, 1, 0, 0);
    private static final Set<String> FULFILLED = set("SHIPPED", "DELIVERED", "RETURNING", "COMPLETED");
    private static final Set<String> STATES = set("PENDING", "CONFIRMED", "SHIPPED", "DELIVERED", "RETURNING", "COMPLETED", "CANCELLED");
    private static final Set<String> CONFIRM_ACTIONS = set("更新订单状态", "更新订单状态（兼容旧版空表单请求）", "新增订单");
    private static final Set<String> TRANSITION_ACTIONS = set("状态回退", "状态变更", "确认订单");
    // These legacy endpoints only returned normally after their synchronous service transaction succeeded.
    // The list deliberately excludes ordinary edits, imports, external events, and cancellation.
    private static final Set<String> FULFILLMENT_ACTIONS = set("发货", "确认送达", "完成订单", "确认归还（填退货单号）",
            "确认自提", "确认客户已自提并送达", "执行直发", "租客直发下一单（机器不回仓库，本单不完结、继续等验机）");
    private PayrollAuditEvidenceResolver() {}
    private static Set<String> set(String... values) { return new HashSet<>(Arrays.asList(values)); }
    static String str(Object value) { return value == null ? "" : value.toString(); }
    static JsonNode payload(Object detail) {
        try {
            JsonNode node = JSON.readTree(str(detail));
            for (int i = 0; i < 2 && node != null && node.isTextual(); i++) node = JSON.readTree(node.asText());
            return node != null && node.isObject() ? node : null;
        } catch (Exception ignored) { return null; }
    }
    private static boolean hasMirrors(JsonNode data) {
        return data.path("_audit").has("before") || data.path("_audit").has("after");
    }
    private static boolean completeMirrors(JsonNode data) {
        return !hasMirrors(data) || (data.path("_audit").path("before").isObject() && data.path("_audit").path("after").isObject());
    }
    private static JsonNode after(JsonNode data) {
        return hasMirrors(data) ? data.path("_audit").path("after") : data.has("after") ? data.path("after") : data;
    }
    private static String state(JsonNode data) {
        JsonNode node = after(data);
        return node.path("toStatus").asText(node.path("status").asText(node.path("after_status").asText("")));
    }
    private static String beforeState(JsonNode data) {
        JsonNode before = hasMirrors(data) ? data.path("_audit").path("before") : data.path("before");
        return before.path("status").asText(data.path("before_status").asText(data.path("fromStatus").asText("")));
    }
    private static boolean explicitBefore(JsonNode data) {
        return hasMirrors(data) || data.has("before") || data.has("before_status") || data.has("fromStatus");
    }
    private static boolean successful(JsonNode data) {
        return !data.has("_audit") || (data.path("_audit").isObject()
                && "SUCCESS".equals(data.path("_audit").path("outcome").asText("")));
    }
    private static Set<String> orderIds(JsonNode data) {
        Set<String> ids = new LinkedHashSet<>();
        for (JsonNode node : Arrays.asList(data, data.path("before"), data.path("after"), data.path("_audit").path("before"), data.path("_audit").path("after"))) {
            for (String key : Arrays.asList("orderId", "id")) {
                String id = node.path(key).asText("");
                if (id.matches("[0-9]+")) ids.add(id);
            }
        }
        return ids;
    }
    private static LocalDateTime time(Object value) {
        try { return LocalDateTime.parse(str(value).replace(' ', 'T')); } catch (Exception ignored) { return null; }
    }
    private static boolean firstTransition(JsonNode data, String action) {
        if (!completeMirrors(data)) return false;
        if (!explicitBefore(data)) return CONFIRM_ACTIONS.contains(action);
        return "PENDING".equals(beforeState(data)) || ("新增订单".equals(action) && beforeState(data).isEmpty());
    }
    private static boolean committedState(JsonNode data, String action, String state) {
        if (!completeMirrors(data) || !("CONFIRMED".equals(state) || FULFILLED.contains(state))) return false;
        if (hasMirrors(data)) return true;
        return TRANSITION_ACTIONS.contains(action) && explicitBefore(data) && STATES.contains(beforeState(data));
    }
    private static Comparator<Map<String,Object>> chronology() {
        return Comparator.comparing((Map<String,Object> row) -> str(row.get("createTime")))
                .thenComparing(row -> { try { return new java.math.BigInteger(str(row.get("id"))); } catch (Exception ignored) { return java.math.BigInteger.ZERO; } });
    }
    public static Map<String,Object> resolve(Map<String,Object> order, List<Map<String,Object>> audits,
                                             Map<String,Integer> aliases, boolean ownerValid, LocalDateTime now) {
        Index index = new Index(Collections.singletonList(order), aliases, now);
        audits.forEach(index::accept);
        return index.result(order, ownerValid);
    }

    /** Route by payload identity first, falling back to exact legacy target aliases only.
     * No raw audit body or Jackson tree survives this call. */
    static final class Index {
        final Map<String,Accumulator> byId = new HashMap<>();
        final Map<String,Set<Accumulator>> byTarget = new HashMap<>();
        final Map<String,Integer> aliases;
        final LocalDateTime now;
        Index(List<Map<String,Object>> orders, Map<String,Integer> aliases, LocalDateTime now) {
            this.aliases=aliases; this.now=now;
            for(Map<String,Object> order:orders) {
                String id=str(order.get("orderId")), number=str(order.get("orderNo"));
                Accumulator acc=new Accumulator(); byId.put(id,acc);
                for(String key:Arrays.asList(id,number)) if(!key.isEmpty())
                    for(String target:Arrays.asList(key,"订单 "+key))
                        byTarget.computeIfAbsent(target,k->new LinkedHashSet<>()).add(acc);
            }
        }
        void accept(Map<String,Object> audit) {
            JsonNode data=payload(audit.get("detail"));
            boolean valid=data!=null || str(audit.get("detail")).trim().isEmpty();
            if(data==null)data=JSON.createObjectNode();
            Set<String> ids=orderIds(data);
            String target=str(audit.get("target"));
            if(ids.isEmpty()){
                for(Accumulator acc:byTarget.getOrDefault(target, Collections.emptySet()))
                    acc.accept(audit,data,valid,aliases.getOrDefault(target,0)>1,now);
            }else for(String id:ids){
                Accumulator acc=byId.get(id);
                if(acc!=null)acc.accept(audit,data,valid,ids.size()>1,now);
            }
        }
        Map<String,Object> result(Map<String,Object> order, boolean ownerValid) {
            return byId.get(str(order.get("orderId"))).result(ownerValid,now);
        }
    }
    private static final class Accumulator {
        final List<Map<String,Object>> evidence = new ArrayList<>(), confirmations = new ArrayList<>(), bounds = new ArrayList<>();
        final List<LocalDateTime> later = new ArrayList<>();
        boolean ambiguous, sawFailed, sawIncomplete, sawEdit, sawLater;
        void accept(Map<String,Object> audit, JsonNode data, boolean valid, boolean identityAmbiguous, LocalDateTime now) {
            String action = str(audit.get("action")), status = state(data);
            boolean success = successful(data), complete = completeMirrors(data);
            boolean known = CONFIRM_ACTIONS.contains(action) || TRANSITION_ACTIONS.contains(action)
                    || FULFILLMENT_ACTIONS.contains(action) || "修改订单".equals(action);
            if (!known && status.isEmpty()) return;
            boolean committedEdit = "修改订单".equals(action) && hasMirrors(data) && complete;
            boolean positive = valid && success && complete && (CONFIRM_ACTIONS.contains(action) || TRANSITION_ACTIONS.contains(action) || committedEdit)
                    && "CONFIRMED".equals(status) && firstTransition(data, action);
            boolean observed = valid && success && complete && (committedState(data, action, status)
                    || (FULFILLMENT_ACTIONS.contains(action)
                        && (!(hasMirrors(data) || data.has("after") || data.has("after_status")) || FULFILLED.contains(status))));
            boolean negative = valid && success && complete && (observed || FULFILLED.contains(status) || "CANCELLED".equals(status));
            LocalDateTime at = time(audit.get("createTime"));
            boolean prePolicy = observed && at != null && at.isBefore(POLICY_START) && !at.isAfter(now);
            String kind = !success ? "FAILED" : !valid || !complete ? "INCOMPLETE_SNAPSHOT" : positive ? "FIRST_CONFIRMATION"
                    : prePolicy ? "PRE_POLICY_BOUND" : observed ? "FULFILLMENT_STATE" : "修改订单".equals(action) ? "EDIT_STATE" : "STATE_ONLY";
            Map<String,Object> safe = new LinkedHashMap<>();
            safe.put("id", str(audit.get("id"))); safe.put("action", action); safe.put("operatorName", str(audit.get("operatorName")));
            safe.put("createTime", at == null ? audit.get("createTime") : at.toString());
            safe.put("recordedStatus", status); safe.put("beforeStatus", beforeState(data)); safe.put("evidenceType", kind);
            safe.put("outcome", data.has("_audit") ? data.path("_audit").path("outcome").asText("UNKNOWN") : "LEGACY");
            safe.put("confirmationEvidence", positive && !identityAmbiguous);
            safe.put("verifiedFirstTransition", positive && !identityAmbiguous && hasMirrors(data)
                    && (("PENDING".equals(beforeState(data)))
                        || ("新增订单".equals(action) && data.path("_audit").path("before").size() == 0)));
            safe.put("prePolicyEvidence", prePolicy && !identityAmbiguous);
            safe.put("detail", !success ? "操作未成功，不作为确认或归档依据" : !valid || !complete ? "日志状态镜像不完整，需人工核对"
                    : positive ? "明确记录首次确认转换" : prePolicy ? "可证明起算前已确认或履约，不代表首次确认时刻"
                    : "修改订单".equals(action) ? "编辑记录保留了状态，未单独证明首次确认" : status.isEmpty() ? "仅记录履约操作，未记录首次确认时刻" : "记录状态：" + status);
            evidence.add(safe);
            if (identityAmbiguous && success && known) ambiguous = true;
            if (positive && !identityAmbiguous && at != null) confirmations.add(safe);
            if (prePolicy && !identityAmbiguous) bounds.add(safe);
            if (negative && !identityAmbiguous && at != null) later.add(at);
            sawFailed |= !success; sawIncomplete |= !valid || !complete;
            sawEdit |= success && "修改订单".equals(action) && !positive && !observed;
            sawLater |= success && valid && complete && (observed || FULFILLED.contains(status) || TRANSITION_ACTIONS.contains(action));
        }
        Map<String,Object> result(boolean ownerValid, LocalDateTime now) {
            confirmations.sort(chronology()); bounds.sort(chronology());
            Map<String,Object> result = new LinkedHashMap<>();
            result.put("evidence", evidence); result.put("canReview", true); result.put("canReconcile", false); result.put("classification", "UNRESOLVED");
            String reasonCode, reason;
            if (ambiguous) { reasonCode = "AMBIGUOUS_ORDER"; reason = "日志订单身份不唯一或前后订单 ID 冲突，需核对关联"; }
            else if (!confirmations.isEmpty()) {
                Map<String,Object> first = confirmations.get(0); LocalDateTime at = time(first.get("createTime"));
                if (at.isAfter(now) || later.stream().anyMatch(t -> t.isBefore(at))) {
                    reasonCode = "CONFLICT"; reason = "确认日志与更早的已确认、履约或取消记录冲突，月份待核对";
                } else if (!ownerValid) { reasonCode = "OWNER_UNCLEAR"; reason = "订单创建人缺失或无有效员工记录，归属待核对"; }
                else {
                    reasonCode = "AUDIT_READY"; reason = "已找到最早有效确认日志，等待系统核定";
                    result.put("canReconcile", true); result.put("classification", at.isBefore(POLICY_START) ? "BEFORE_POLICY" : "AUDIT_READY");
                    result.put("confirmedAt", at.toString()); result.put("confirmedMonth", at.toString().substring(0,7));
                    result.put("evidenceKind", "AUDIT"); result.put("evidenceSource", "AUDIT");
                    result.put("evidenceRef", "audit-log:" + first.get("id")); result.put("evidenceOperatorName", first.get("operatorName"));
                }
            } else if (!bounds.isEmpty()) {
                Map<String,Object> bound = bounds.get(0);
                reasonCode = "PRE_POLICY_PROVEN"; reason = "日志证明起算前已确认或履约；首次确认时间未记录，不计入、不阻挡本月工资";
                result.put("canReconcile", true); result.put("classification", "BEFORE_POLICY"); result.put("monthUnknown", false);
                result.put("confirmedAt", null); result.put("evidenceKind", "PRE_POLICY"); result.put("evidenceSource", "PRE_POLICY");
                result.put("evidenceLabel", "起算前状态／履约依据"); result.put("evidenceObservedAt", bound.get("createTime"));
                result.put("evidenceRef", "audit-log:" + bound.get("id")); result.put("evidenceOperatorName", bound.get("operatorName"));
            } else if (sawIncomplete) { reasonCode = "INCOMPLETE_SNAPSHOT"; reason = "已有日志，但状态镜像或格式不完整，需核对确认依据"; }
            else if (sawEdit) { reasonCode = "EDIT_STATE_ONLY"; reason = "已有编辑日志，但仅保留当时状态，未记录首次状态转换"; }
            else if (sawLater) { reasonCode = "FIRST_TRANSITION_UNKNOWN"; reason = "已有确认或履约状态记录，但未记录首次确认时刻，月份待核对"; }
            else if (sawFailed) { reasonCode = "FAILED_ONLY"; reason = "仅找到失败或回滚的操作记录，缺少成功确认依据"; }
            else { reasonCode = "MISSING_EVIDENCE"; reason = "未查询到可关联的有效确认或履约日志，需补充依据"; }
            result.put("canReview", !Boolean.TRUE.equals(result.get("canReconcile"))); result.put("reasonCode", reasonCode); result.put("reason", reason);
            return result;
        }
    }
}
