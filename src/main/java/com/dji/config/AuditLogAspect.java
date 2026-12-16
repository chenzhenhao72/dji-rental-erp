package com.dji.config;

import com.dji.common.Auditable;
import com.dji.entity.AuditLog;
import com.dji.entity.RentalOrder;
import com.dji.entity.User;
import com.dji.repository.AuditLogRepository;
import com.dji.repository.RentalOrderRepository;
import com.dji.repository.UserRepository;
import com.dji.security.LoginUser;
import com.dji.security.TokenService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 审计日志 AOP 切面。
 * 自动拦截 Controller 中的 POST/PUT/DELETE 和 @Auditable 方法，异步写库。
 */
@Slf4j
@Aspect
@Component
@RequiredArgsConstructor
public class AuditLogAspect {

    private static final Set<String> SENSITIVE_FIELDS = new HashSet<>(Arrays.asList(
            "password", "querypassword", "oldpassword", "newpassword", "token", "accesstoken",
            "cookie", "cookie2", "authorization", "secret", "signature", "sign", "hmac", "nonce"
    ));

    private final AuditLogRepository auditLogRepository;
    private final TokenService tokenService;
    private final ObjectMapper objectMapper;
    private final UserRepository userRepository;
    private final RentalOrderRepository rentalOrderRepository;

    /** 拦截 Controller 下所有 POST/PUT/DELETE 以及 @Auditable 标注的方法 */
    @Around("within(com.dji.controller..*) && (" +
            "@annotation(org.springframework.web.bind.annotation.PostMapping) || " +
            "@annotation(org.springframework.web.bind.annotation.PutMapping) || " +
            "@annotation(org.springframework.web.bind.annotation.DeleteMapping) || " +
            "@annotation(com.dji.common.Auditable))")
    public Object audit(ProceedingJoinPoint pjp) throws Throwable {
        Object result = pjp.proceed();

        try {
            Method method = ((MethodSignature) pjp.getSignature()).getMethod();
            if (method.getDeclaringClass() == com.dji.controller.PayrollController.class
                    && "reconcile".equals(method.getName()) && pjp.getArgs()[0] instanceof com.dji.controller.PayrollController.Reconcile
                    && ((com.dji.controller.PayrollController.Reconcile)pjp.getArgs()[0]).isDryRun()) return result;

            String methodName = method.getDeclaringClass().getSimpleName() + "." + method.getName();

            // 跳过 GET 读操作（除非显式标注 @Auditable）
            Auditable auditable = method.getAnnotation(Auditable.class);
            boolean isWrite = method.isAnnotationPresent(PostMapping.class)
                    || method.isAnnotationPresent(PutMapping.class)
                    || method.isAnnotationPresent(DeleteMapping.class);
            if (!isWrite && auditable == null) {
                log.debug("{} 跳过: 非写操作", methodName);
                return result;
            }
            // 跳过语义上的只读操作（如"查询"、"检查"），即使用了 POST
            if (auditable == null && isReadOperation(method)) {
                log.debug("{} 跳过: 只读语义", methodName);
                return result;
            }

            String module = resolveModule(method);
            String action = resolveAction(method, auditable);
            if (module == null || action == null) {
                log.warn("{} module/action 为空: module={}, action={}", methodName, module, action);
                return result;
            }

            String target = resolveTarget(pjp, method, auditable);
            String detail = resolveDetail(pjp, method, auditable);
            String operator = resolveOperator(pjp, method, auditable);

            saveLogAsync(module, action, target, detail, operator);
        } catch (Exception e) {
            log.warn("[AUDIT] 日志失败，不影响主流程: {}", e.getMessage());
        }

        return result;
    }

    // ═══════════════════════════════════════════════
    //  解析
    // ═══════════════════════════════════════════════

    private String resolveModule(Method method) {
        Api api = method.getDeclaringClass().getAnnotation(Api.class);
        if (api != null && api.tags().length > 0) return api.tags()[0];
        return method.getDeclaringClass().getSimpleName().replace("Controller", "");
    }

    private String resolveAction(Method method, Auditable auditable) {
        if (auditable != null) return auditable.action();
        ApiOperation op = method.getAnnotation(ApiOperation.class);
        return op != null ? op.value() : method.getName();
    }

    private String resolveTarget(ProceedingJoinPoint pjp, Method method, Auditable auditable) {
        if (method.getDeclaringClass() == com.dji.controller.PayrollController.class) return "工资操作";
        if (isXianyuIngest(method)) {
            return "xianyu-ingest";
        }
        if (isSellerCookieUpdate(method)) {
            return "xianyu-seller-cookie";
        }
        if (auditable != null && !auditable.target().isEmpty()) {
            return evaluateSpEL(auditable.target(), pjp, method);
        }
        Object[] args = pjp.getArgs();
        if (args == null || args.length == 0) return null;
        // 优先在所有参数中查找业务标识字段（orderNo / name / sn 等）
        for (Object arg : args) {
            if (arg == null) continue;
            if (arg instanceof String || arg instanceof Number) continue;
            String val = tryReadField(arg, "orderNo", "name", "sn", "description", "username",
                    "customerName", "equipmentName", "categoryName", "logisticsCompanyName");
            if (val != null && !val.startsWith(arg.getClass().getName())) {
                return val;
            }
        }
        // 回退到第一个非空基本类型参数（如 id），优先解析为业务编号
        for (Object arg : args) {
            if (arg == null) continue;
            if (arg instanceof Number) {
                String businessId = tryResolveBusinessId((Number) arg);
                if (businessId != null) return businessId;
                return String.valueOf(arg);
            }
            if (arg instanceof String || arg instanceof Boolean) {
                return String.valueOf(arg);
            }
        }
        return null;
    }

    private String resolveDetail(ProceedingJoinPoint pjp, Method method, Auditable auditable) {
        if (method.getDeclaringClass() == com.dji.controller.PayrollController.class) return "{\"endpoint\":\"/api/payroll\",\"redacted\":true}";
        String action = resolveAction(method, auditable);
        // Cookie 更新请求包含完整上游登录凭据。无论账号级或旧版全局入口，审计均只保留
        // 固定安全元数据，避免通用 DTO 序列化把 Cookie 明文写入 audit_log.detail。
        if (isSellerCookieUpdate(method)) {
            return "{\"credential\":\"cookie\",\"redacted\":true}";
        }
        // 入库接口携带共享密钥、HMAC、nonce 和客户快照。审计只保留明确允许的安全元数据，
        // 严禁进入通用参数序列化逻辑，避免凭据或客户隐私落库。
        if (isXianyuIngest(method)) {
            return resolveXianyuIngestSafeDetail(pjp, method);
        }
        // 登录/改密：不记录完整 body，只记用户名
        if ("用户登录".equals(action) || (action != null && action.contains("密码"))) {
            Object[] args = pjp.getArgs();
            if (args != null && args.length > 0 && args[0] != null) {
                String username = tryReadField(args[0], "username");
                if (username != null) {
                    return "{\"username\":\"" + username + "\"}";
                }
            }
            return "{\"redacted\":true}";
        }
        if (auditable != null && !auditable.detail().isEmpty()) {
            return evaluateSpEL(auditable.detail(), pjp, method);
        }
        Object[] args = pjp.getArgs();
        if (args == null || args.length == 0) return null;
        Parameter[] params = method.getParameters();
        // 1. 优先提取 @RequestBody 参数或复杂对象（DTO / Entity）
        for (int i = 0; i < args.length && i < params.length; i++) {
            Object arg = args[i];
            if (arg == null || arg instanceof String || arg instanceof Number || arg instanceof Boolean) continue;
            if (arg instanceof javax.servlet.ServletRequest || arg instanceof javax.servlet.ServletResponse) continue;
            try {
                return redactSensitiveJson(objectMapper.writeValueAsString(arg));
            } catch (Exception e) {
                log.debug("序列化参数失败: {}", e.getMessage());
            }
        }
        // 2. 没有请求体时，收集 @RequestParam 参数生成 KV 详情（如 status）
        Map<String, Object> paramMap = new LinkedHashMap<>();
        for (int i = 0; i < args.length && i < params.length; i++) {
            if (args[i] == null) continue;
            if (args[i] instanceof javax.servlet.ServletRequest || args[i] instanceof javax.servlet.ServletResponse) continue;
            String name = params[i].getName();
            if ("id".equals(name) || "ids".equals(name) || "current".equals(name) || "size".equals(name)) continue;
            if (isSensitiveField(name)) {
                paramMap.put(name, "***");
            } else {
                paramMap.put(name, args[i]);
            }
        }
        if (!paramMap.isEmpty()) {
            try {
                return objectMapper.writeValueAsString(paramMap);
            } catch (Exception e) {
                log.debug("序列化参数失败: {}", e.getMessage());
            }
        }
        return null;
    }

    private String resolveXianyuIngestSafeDetail(ProceedingJoinPoint pjp, Method method) {
        Map<String, Object> safe = new LinkedHashMap<>();
        safe.put("endpoint", "/api/xianyu/ingest");
        Object[] args = pjp.getArgs();
        Parameter[] params = method.getParameters();
        for (int i = 0; i < args.length && i < params.length; i++) {
            RequestHeader header = params[i].getAnnotation(RequestHeader.class);
            if (header != null && "X-Erp-Agent-Id".equals(header.value()) && args[i] != null) {
                String agentId = String.valueOf(args[i]);
                safe.put("agentId", agentId.matches("[A-Za-z0-9._-]{1,100}") ? agentId : "invalid");
            }
            if (args[i] instanceof javax.servlet.http.HttpServletRequest) {
                safe.put("remoteAddr", ((javax.servlet.http.HttpServletRequest) args[i]).getRemoteAddr());
            }
        }
        try {
            return objectMapper.writeValueAsString(safe);
        } catch (Exception e) {
            return "{\"endpoint\":\"/api/xianyu/ingest\"}";
        }
    }

    private boolean isXianyuIngest(Method method) {
        return method != null
                && "com.dji.controller.XianyuController".equals(method.getDeclaringClass().getName())
                && "ingest".equals(method.getName());
    }

    private boolean isSellerCookieUpdate(Method method) {
        if (method == null) return false;
        String className = method.getDeclaringClass().getName();
        if ("com.dji.controller.XianyuSellerSessionRefreshController".equals(className)
                && "refresh".equals(method.getName())) return true;
        if (!"updateCookie".equals(method.getName())) return false;
        return "com.dji.controller.XianyuSellerController".equals(className)
                || "com.dji.controller.XianyuSellerAccountController".equals(className);
    }

    private static boolean isSensitiveField(String name) {
        return name != null && SENSITIVE_FIELDS.contains(name.replace("_", "").replace("-", "")
                .toLowerCase(java.util.Locale.ROOT));
    }

    private String redactSensitiveJson(String json) {
        if (json == null || json.isEmpty()) return json;
        try {
            JsonNode node = objectMapper.readTree(json);
            redactNode(node);
            return objectMapper.writeValueAsString(node);
        } catch (Exception e) {
            return json;
        }
    }

    private void redactNode(JsonNode node) {
        if (node == null || !node.isObject()) return;
        ObjectNode obj = (ObjectNode) node;
        java.util.List<String> names = new java.util.ArrayList<>();
        obj.fieldNames().forEachRemaining(names::add);
        for (String name : names) {
            JsonNode child = obj.get(name);
            if (isSensitiveField(name)) {
                obj.put(name, "***");
            } else if (child != null && child.isObject()) {
                redactNode(child);
            } else if (child != null && child.isArray()) {
                for (JsonNode item : child) {
                    redactNode(item);
                }
            }
        }
    }

    private String resolveOperator(ProceedingJoinPoint pjp, Method method, Auditable auditable) {
        if (auditable != null && !auditable.operator().isEmpty()) {
            return evaluateSpEL(auditable.operator(), pjp, method);
        }
        String action = resolveAction(method, auditable);
        if ("用户登录".equals(action) && pjp.getArgs().length > 0) {
            String username = tryReadField(pjp.getArgs()[0], "username");
            if (username != null && !username.isEmpty()) {
                User user = userRepository.findByUsername(username);
                if (user != null && user.getName() != null) return user.getName();
                return username;
            }
        }
        // 从当前请求上下文中获取操作人（在异步线程之前调用）
        return getCurrentOperator();
    }

    private String getCurrentOperator() {
        try {
            ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
            if (attrs == null) return null;
            LoginUser loginUser = tokenService.getLoginUser(attrs.getRequest());
            if (loginUser == null) return null;
            return loginUser.getName() != null ? loginUser.getName() : loginUser.getUsername();
        } catch (Exception e) {
            log.debug("获取当前用户失败: {}", e.getMessage());
            return null;
        }
    }

    // ═══════════════════════════════════════════════
    //  辅助
    // ═══════════════════════════════════════════════

    /** 通过 @ApiOperation 值判断是否为只读操作，跳过日志记录 */
    private boolean isReadOperation(Method method) {
        ApiOperation op = method.getAnnotation(ApiOperation.class);
        if (op == null) return false;
        String v = op.value();
        return v.contains("查询") || v.contains("检查") || v.contains("获取")
                || v.contains("详情") || v.contains("列表") || v.contains("分页");
    }

    private String tryReadField(Object obj, String... fields) {
        for (String f : fields) {
            try {
                Method getter = obj.getClass().getMethod("get" + Character.toUpperCase(f.charAt(0)) + f.substring(1));
                Object val = getter.invoke(obj);
                if (val != null) return String.valueOf(val);
            } catch (Exception ignored) { }
        }
        return null;
    }

    /** 数值参数视为 DB 主键，尝试查业务编号（如 orderNo）提升可读性 */
    private String tryResolveBusinessId(Number id) {
        if (rentalOrderRepository != null) {
            try {
                RentalOrder order = rentalOrderRepository.findById(id.longValue());
                if (order != null && order.getOrderNo() != null) {
                    return "订单 " + order.getOrderNo();
                }
            } catch (Exception ignored) { }
        }
        return null;
    }

    private String evaluateSpEL(String expr, ProceedingJoinPoint pjp, Method method) {
        if (expr.isEmpty()) return null;
        Object[] args = pjp.getArgs();
        Parameter[] params = method.getParameters();
        for (int i = 0; i < params.length; i++) {
            if (expr.equals("#" + params[i].getName()) && args[i] != null) {
                return String.valueOf(args[i]);
            }
        }
        return expr;
    }

    @Async
    public void saveLogAsync(String module, String action, String target, String detail, String operator) {
        AuditLog entry = new AuditLog();
        entry.setModule(module);
        entry.setAction(action);
        entry.setTarget(target);
        entry.setDetail(detail);
        if (operator != null && !operator.isEmpty()) {
            entry.setOperatorName(operator);
        }
        auditLogRepository.insert(entry);
        log.info("[AUDIT] {} | {} | {} | {}", module, action, target, operator);
    }
}
