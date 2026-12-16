package com.dji.service;

import com.dji.common.util.RedisUtil;
import com.dji.config.XianyuSellerProperties;
import com.dji.exception.SellerPermissionDeniedException;
import com.dji.exception.SellerSessionExpiredException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.apache.http.Header;
import org.apache.http.HttpEntity;
import org.apache.http.NameValuePair;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.entity.UrlEncodedFormEntity;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.message.BasicNameValuePair;
import org.apache.http.util.EntityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * 闲鱼卖家中心 Mtop 协议客户端。
 *
 * <p>对应 goofish-client 的 BaseMtopService + TokenManager + CookieStore：
 * <ul>
 *   <li>URL: {@code https://h5api.m.goofish.com/h5/{api}/1.0/}</li>
 *   <li>公共参数: appKey=XIANYU_MTOP_APP_KEY / jsv=2.7.2 / dataType=json / type=originaljson /
 *       sessionOption=AutoLoginOnly / accountSite=xianyu / t / v=1.0 / sign</li>
 *   <li>sign = MD5(token & t & appKey & data)，token 取自 Cookie 的 _m_h5_tk（下划线前段）</li>
 *   <li>卖家中心请求头：Origin/Referer=seller.goofish.com、idle_site_biz_code=COMMONPRO</li>
 *   <li>每次响应解析 Set-Cookie 更新 Cookie/Token 并回写 Redis；会话类错误最多重试一次</li>
 * </ul>
 * 日志与异常消息全程不输出完整 Cookie / _m_h5_tk / sign。
 */
@Slf4j
@Component
public class XianyuSellerMtopClient {

    /** 卖家订单列表接口 */
    public static final String API_SOLD_LIST = "mtop.taobao.idle.trade.merchant.sold.get";
    /** 卖家订单详情接口 */
    public static final String API_SOLD_DETAIL = "mtop.taobao.idle.trade.merchant.full.info";
    /** 卖家工作台当前登录商户身份：返回 displayName/displayNick/avatar。 */
    public static final String API_LOGIN_MERCHANT_INFO =
            "mtop.alibaba.idle.seller.platform.query.login.merchant.info";

    private static final String BASE_URL = "https://h5api.m.goofish.com";
    private static final String API_PREFIX = "h5";
    private static final String DEFAULT_VERSION = "1.0";
    private static final String APP_KEY = System.getenv().getOrDefault("XIANYU_MTOP_APP_KEY", "");
    private static final String JSV = "2.7.2";
    private static final String DATA_TYPE = "json";
    private static final String TYPE = "originaljson";
    private static final String SESSION_OPTION = "AutoLoginOnly";
    private static final String ACCOUNT_SITE = "xianyu";
    private static final String SPM_CNT = "a21ybx.undefined.0.0";
    private static final String SPM_PRE = "a21ybx.undefined.0.0";
    private static final String SELLER_ORIGIN = "https://seller.goofish.com";
    private static final String SELLER_REFERER =
            "https://seller.goofish.com/?site=COMMONPRO#/seller-trade/order-manage";
    private static final String SELLER_BIZ_CODE = "COMMONPRO";
    private static final String USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    private static final String TOKEN_COOKIE_NAME = "_m_h5_tk";
    private static final String SESSION_IDENTITY_COOKIE_NAME = "cookie2";

    /** 会话类错误：刷新 Token 后最多重试一次，仍失败抛 SellerSessionExpiredException */
    private static final Set<String> SESSION_ERROR_CODES = Collections.unmodifiableSet(
            new LinkedHashSet<>(Arrays.asList(
                    "FAIL_SYS_USER_VALIDATE",
                    "FAIL_SYS_TOKEN_EXPIRED",
                    // 服务端真实错误码拼写为 EXOIRED（历史笔误），必须一并识别才能触发 Token 刷新重试
                    "FAIL_SYS_TOKEN_EXOIRED",
                    "FAIL_SYS_SESSION_EXPIRED",
                    "FAIL_SYS_TOKEN_EMPTY",
                    "FAIL_SYS_TOKEN_ILLEGAL")));

    /** 权限类错误：PERMISSION_EXCEPTION / 无权限访问 → SellerPermissionDeniedException */
    private static final Set<String> PERMISSION_ERROR_CODES = Collections.unmodifiableSet(
            new LinkedHashSet<>(Arrays.asList("PERMISSION_EXCEPTION")));

    private final XianyuSellerProperties properties;
    private final RedisUtil redisUtil;
    private final ObjectMapper objectMapper;
    private final CloseableHttpClient httpClient;

    private final Object stateLock = new Object();
    private volatile String cookie = "";
    private volatile String token = "";

    /**
     * 多账号会话缓存（accountId -&gt; 独立 Cookie/Token），与上面单账号字段完全独立，
     * 互不影响：旧的无参 execute/isCookieConfigured/reloadCookie 方法（含既有单元测试）
     * 继续使用单账号字段；新的按账号 execute/isCookieConfigured/reloadAccountCookie
     * 方法使用本缓存，供多账号同步功能使用。
     */
    private final Map<Long, SessionState> accountSessions = new ConcurrentHashMap<>();

    /** 账号 Cookie 落库仓库（字段注入，非必需，避免影响既有构造函数与单元测试） */
    @Autowired(required = false)
    private com.dji.repository.XianyuSellerAccountRepository accountRepository;

    private static final class SessionState {
        final Object lock = new Object();
        volatile String cookie = "";
        volatile String token = "";
        volatile long generation = 0L;
    }

    private static final class RequestSnapshot {
        final String cookie;
        final String token;
        final long generation;

        RequestSnapshot(String cookie, String token, long generation) {
            this.cookie = cookie;
            this.token = token;
            this.generation = generation;
        }
    }

    /**
     * Agent 推送 Cookie 的隔离验证结果。该对象只在内存中存在，绝不包含日志序列化逻辑。
     */
    public static final class VerifiedSellerCookie {
        private final String cookie;
        private final Map<String, Object> identity;

        VerifiedSellerCookie(String cookie, Map<String, Object> identity) {
            this.cookie = cookie;
            this.identity = Collections.unmodifiableMap(new LinkedHashMap<>(identity));
        }

        public String getCookie() {
            return cookie;
        }

        public Map<String, Object> getIdentity() {
            return identity;
        }
    }

    @Autowired
    public XianyuSellerMtopClient(XianyuSellerProperties properties,
                                  RedisUtil redisUtil,
                                  ObjectMapper objectMapper) {
        this.properties = properties;
        this.redisUtil = redisUtil;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClients.custom()
                // Cookie 由本类自管（手动 Cookie 头 + Set-Cookie 解析回写，对应 TS CookieStore），
                // 必须禁用 HttpClient 内置 cookie 管理，否则会追加第二个 Cookie 头导致会话冲突。
                .disableCookieManagement()
                .disableAutomaticRetries()
                .setDefaultRequestConfig(RequestConfig.custom()
                        .setConnectTimeout(properties.getRequestTimeout())
                        .setSocketTimeout(properties.getRequestTimeout())
                        .setConnectionRequestTimeout(properties.getRequestTimeout())
                        .build())
                .build();
    }

    /** 仅供测试注入自定义 HttpClient */
    XianyuSellerMtopClient(XianyuSellerProperties properties,
                           RedisUtil redisUtil,
                           ObjectMapper objectMapper,
                           CloseableHttpClient httpClient) {
        this.properties = properties;
        this.redisUtil = redisUtil;
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
    }

    @PostConstruct
    public void init() {
        String loaded = null;
        try {
            loaded = redisUtil.get(properties.getCookieRedisKey());
        } catch (Exception e) {
            log.warn("读取闲鱼卖家 Cookie（Redis）失败，尝试环境变量兜底: {}", e.getMessage());
        }
        if (loaded == null || loaded.trim().isEmpty()) {
            loaded = properties.getCookie();
        }
        if (loaded != null && !loaded.trim().isEmpty()) {
            synchronized (stateLock) {
                this.cookie = sanitizeCookie(loaded);
                this.token = extractToken(this.cookie);
            }
            log.info("闲鱼卖家中心 Cookie 已加载（_m_h5_tk Token 已初始化）");
        } else {
            log.warn("闲鱼卖家中心 Cookie 未配置：请通过 POST /api/xianyu/seller/cookie 更新，"
                    + "或配置环境变量 XIANYU_SELLER_COOKIE");
        }
    }

    public boolean isCookieConfigured() {
        return cookie != null && !cookie.trim().isEmpty();
    }

    /**
     * 更新卖家 Cookie（内存 + Redis 持久化，免重启），并刷新 _m_h5_tk Token。
     */
    public void reloadCookie(String cookie) {
        if (cookie == null || cookie.trim().isEmpty()) {
            throw new IllegalArgumentException("Cookie 不能为空");
        }
        String trimmed = cookie.trim();
        if (trimmed.length() > 32768) {
            throw new IllegalArgumentException("Cookie 长度异常（超过 32768 字符）");
        }
        String sanitized = sanitizeCookie(trimmed);
        try {
            redisUtil.setForever(properties.getCookieRedisKey(), sanitized);
        } catch (Exception e) {
            throw new IllegalStateException("闲鱼卖家 Cookie 写入 Redis 失败", e);
        }
        synchronized (stateLock) {
            this.cookie = sanitized;
            this.token = extractToken(this.cookie);
        }
        log.info("闲鱼卖家中心 Cookie 已更新（_m_h5_tk Token 已刷新）");
    }

    /**
     * 去除 Cookie 字符串中的反斜杠转义（如粘贴来源产生的 {@code \_}）。
     * RFC 6265 cookie-octet 不包含反斜杠，剥掉后不改变任何真实 Cookie 名/值。
     */
    static String sanitizeCookie(String cookie) {
        return cookie == null ? null : cookie.replace("\\", "");
    }

    /**
     * 校验账号级 Cookie 并计算不可逆会话诊断指纹。cookie2 是会话字段，
     * 不能作为卖家主体唯一标识；_m_h5_tk 仅用于签名且会轮换，不参与指纹。禁止把原始身份值写入日志。
     */
    public static String sessionIdentityHash(String rawCookie) {
        String sanitized = sanitizeCookie(rawCookie == null ? null : rawCookie.trim());
        Map<String, String> values = parseCookieMap(sanitized);
        String identity = values.get(SESSION_IDENTITY_COOKIE_NAME);
        String tokenCookie = values.get(TOKEN_COOKIE_NAME);
        if (identity == null || identity.trim().isEmpty()) {
            throw new IllegalArgumentException("Cookie 缺少 cookie2，不能确认卖家会话身份");
        }
        if (tokenCookie == null || tokenCookie.trim().isEmpty() || extractToken(sanitized).isEmpty()) {
            throw new IllegalArgumentException("Cookie 缺少有效 _m_h5_tk，不能生成 Mtop 签名");
        }
        return sha256Hex(SESSION_IDENTITY_COOKIE_NAME + ":" + identity.trim());
    }

    static String sha256Hex(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b & 0xff));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 算法不可用", e);
        }
    }

    /**
     * 发送 Mtop 请求（POST）。会话类错误自动刷新 Token 后最多重试一次。
     *
     * @param api  接口名，如 {@link #API_SOLD_LIST}
     * @param data 业务参数（序列化为 JSON 字符串放入 data 字段）
     * @return 完整原始响应 JsonNode（ret + data）
     */
    public JsonNode execute(String api, Map<String, Object> data) throws IOException {
        String dataJson = objectMapper.writeValueAsString(
                data == null ? Collections.emptyMap() : data);
        return executeWithRetry(api, dataJson, false);
    }

    private JsonNode executeWithRetry(String api, String dataJson, boolean retried) throws IOException {
        long t = System.currentTimeMillis();
        String sign = generateSign(token, String.valueOf(t), APP_KEY, dataJson);
        HttpPost post = buildPost(api, dataJson, t, sign);

        String body;
        Header[] setCookieHeaders;
        try (CloseableHttpResponse response = httpClient.execute(post)) {
            setCookieHeaders = response.getHeaders("Set-Cookie");
            HttpEntity entity = response.getEntity();
            body = entity != null ? EntityUtils.toString(entity, StandardCharsets.UTF_8) : "";
        }

        // 无论成功失败，都用 Set-Cookie 刷新 Cookie/Token（对应 TS CookieStore + TokenManager）
        updateFromSetCookie(setCookieHeaders);

        JsonNode json;
        try {
            json = objectMapper.readTree(body);
        } catch (Exception e) {
            throw new IOException("Mtop 响应非 JSON，已脱敏: " + redact(body));
        }

        String retCode = firstRetCode(json);
        if (retCode == null) {
            throw new IOException("Mtop 响应缺少 ret 状态");
        }
        if (isPermissionError(retCode, json)) {
            throw new SellerPermissionDeniedException(
                    "闲鱼卖家中心无权限访问（ret=" + retCode + "）。"
                            + "请确认当前账号能正常打开 "
                            + "https://seller.goofish.com/?site=COMMONPRO#/seller-trade/order-manage");
        }
        if (isSessionError(retCode, json)) {
            if (!retried) {
                log.warn("闲鱼卖家会话异常（{}），已刷新 Cookie/Token，最多重试一次", retCode);
                return executeWithRetry(api, dataJson, true);
            }
            throw new SellerSessionExpiredException(
                    "闲鱼卖家会话已过期（ret=" + retCode + "）。"
                            + "请重新登录卖家中心，并通过 POST /api/xianyu/seller/cookie 更新 Cookie");
        }
        if (!"SUCCESS".equalsIgnoreCase(retCode)) {
            throw new IOException("Mtop 上游请求失败（ret=" + redact(retCode) + "）");
        }
        return json;
    }

    private HttpPost buildPost(String api, String dataJson, long t, String sign) {
        String url = BASE_URL + "/" + API_PREFIX + "/" + api + "/" + DEFAULT_VERSION + "/";
        List<NameValuePair> params = new ArrayList<>();
        params.add(new BasicNameValuePair("appKey", APP_KEY));
        params.add(new BasicNameValuePair("jsv", JSV));
        params.add(new BasicNameValuePair("dataType", DATA_TYPE));
        params.add(new BasicNameValuePair("type", TYPE));
        params.add(new BasicNameValuePair("sessionOption", SESSION_OPTION));
        params.add(new BasicNameValuePair("t", String.valueOf(t)));
        params.add(new BasicNameValuePair("v", DEFAULT_VERSION));
        params.add(new BasicNameValuePair("accountSite", ACCOUNT_SITE));
        params.add(new BasicNameValuePair("timeout", String.valueOf(properties.getRequestTimeout())));
        params.add(new BasicNameValuePair("api", api));
        params.add(new BasicNameValuePair("sign", sign));
        params.add(new BasicNameValuePair("spm_cnt", SPM_CNT));
        params.add(new BasicNameValuePair("spm_pre", SPM_PRE));
        params.add(new BasicNameValuePair("log_id", ""));

        String query = params.stream()
                .map(p -> p.getName() + "=" + urlEncode(p.getValue()))
                .collect(Collectors.joining("&"));

        HttpPost post = new HttpPost(url + "?" + query);
        post.setHeader("Origin", SELLER_ORIGIN);
        post.setHeader("Referer", SELLER_REFERER);
        post.setHeader("Content-Type", "application/x-www-form-urlencoded");
        post.setHeader("User-Agent", USER_AGENT);
        post.setHeader("idle_site_biz_code", SELLER_BIZ_CODE);
        if (isCookieConfigured()) {
            post.setHeader("Cookie", cookie);
        }
        post.setEntity(new UrlEncodedFormEntity(
                Collections.singletonList(new BasicNameValuePair("data", dataJson)),
                StandardCharsets.UTF_8));
        return post;
    }

    private static String urlEncode(String value) {
        try {
            return java.net.URLEncoder.encode(value, StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            return value;
        }
    }

    /**
     * 从 Set-Cookie 头合并 Cookie 并刷新 _m_h5_tk Token；有变化时回写 Redis。
     */
    private boolean updateFromSetCookie(Header[] setCookieHeaders) {
        if (setCookieHeaders == null || setCookieHeaders.length == 0) {
            return false;
        }
        Map<String, String> updated = new LinkedHashMap<>();
        for (Header header : setCookieHeaders) {
            String value = header.getValue();
            if (value == null) {
                continue;
            }
            String pair = value.split(";")[0].trim();
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            updated.put(pair.substring(0, eq).trim(), pair.substring(eq + 1));
        }
        if (updated.isEmpty()) {
            return false;
        }
        synchronized (stateLock) {
            Map<String, String> map = parseCookieMap(this.cookie);
            boolean changed = false;
            for (Map.Entry<String, String> entry : updated.entrySet()) {
                String prev = map.put(entry.getKey(), entry.getValue());
                if (!Objects.equals(prev, entry.getValue())) {
                    changed = true;
                }
            }
            if (changed) {
                this.cookie = formatCookie(map);
                this.token = extractToken(this.cookie);
                try {
                    redisUtil.setForever(properties.getCookieRedisKey(), this.cookie);
                } catch (Exception e) {
                    log.warn("闲鱼卖家 Cookie 回写 Redis 失败（仅内存生效）: {}", e.getMessage());
                }
            }
            return updated.containsKey(TOKEN_COOKIE_NAME);
        }
    }

    private static Map<String, String> parseCookieMap(String cookie) {
        Map<String, String> map = new LinkedHashMap<>();
        if (cookie == null || cookie.trim().isEmpty()) {
            return map;
        }
        for (String part : cookie.split(";")) {
            String p = part.trim();
            int eq = p.indexOf('=');
            if (eq > 0) {
                map.put(p.substring(0, eq).trim(), p.substring(eq + 1));
            }
        }
        return map;
    }

    private static String formatCookie(Map<String, String> map) {
        return map.entrySet().stream()
                .map(e -> e.getKey() + "=" + e.getValue())
                .collect(Collectors.joining("; "));
    }

    /**
     * 从 Cookie 中提取 _m_h5_tk Token（下划线前段），与 TS TokenManager 一致。
     */
    public static String extractToken(String cookie) {
        if (cookie == null) {
            return "";
        }
        for (String part : cookie.split(";")) {
            String p = part.trim();
            int eq = p.indexOf('=');
            if (eq > 0 && TOKEN_COOKIE_NAME.equals(p.substring(0, eq).trim())) {
                String value = p.substring(eq + 1);
                int underscore = value.indexOf('_');
                return underscore > 0 ? value.substring(0, underscore) : value;
            }
        }
        return "";
    }

    /**
     * 生成 Mtop 签名：MD5(token & t & appKey & data)，与 TS generateSign 完全一致。
     */
    public static String generateSign(String token, String t, String appKey, String data) {
        String signStr = (token == null ? "" : token) + "&" + t + "&" + appKey + "&" + data;
        return md5Hex(signStr);
    }

    static String md5Hex(String str) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(str.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b & 0xff));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("MD5 算法不可用", e);
        }
    }

    /**
     * 提取 ret[0] 的错误码（"CODE::消息" 取 CODE 段）。
     */
    static String firstRetCode(JsonNode json) {
        JsonNode ret = json != null ? json.get("ret") : null;
        if (ret == null || !ret.isArray() || ret.isEmpty()) {
            return null;
        }
        String first = ret.get(0).asText("");
        int idx = first.indexOf("::");
        return idx > 0 ? first.substring(0, idx) : first;
    }

    static boolean isSessionError(String retCode, JsonNode json) {
        if (retCode != null && SESSION_ERROR_CODES.contains(retCode)) {
            return true;
        }
        // 登录跳转：data.loginUrl 存在即视为会话失效
        JsonNode data = json != null ? json.get("data") : null;
        JsonNode loginUrl = data != null ? data.get("loginUrl") : null;
        return loginUrl != null && !loginUrl.isNull() && !loginUrl.asText("").trim().isEmpty();
    }

    static boolean isPermissionError(String retCode, JsonNode json) {
        if (retCode != null && PERMISSION_ERROR_CODES.contains(retCode)) {
            return true;
        }
        JsonNode ret = json != null ? json.get("ret") : null;
        if (ret != null && ret.isArray()) {
            for (JsonNode item : ret) {
                String text = item.asText("");
                if (text.contains("无权限访问") || text.contains("无权限")) {
                    return true;
                }
            }
        }
        return false;
    }

    // ==================== 多账号会话（新增，附加式实现，不影响上方单账号逻辑与既有单元测试） ====================

    /** 账号 Cookie 是否已配置（仅查内存会话缓存，调用前应先 {@link #ensureAccountSessionLoaded}） */
    public boolean isCookieConfigured(Long accountId) {
        if (accountId == null) {
            return false;
        }
        SessionState session = accountSessions.get(accountId);
        return session != null && session.cookie != null && !session.cookie.trim().isEmpty();
    }

    /**
     * 若该账号会话尚未加载 Cookie，则用数据库中的 Cookie 兜底加载（用于应用重启后
     * 内存会话缓存为空、但数据库已保存 Cookie 的场景）。已加载的会话不会被覆盖，
     * 避免把数据库里的旧 Cookie 覆盖掉运行中已刷新的新 Cookie。
     */
    public void ensureAccountSessionLoaded(Long accountId, String cookieFromDb) {
        if (accountId == null) {
            return;
        }
        SessionState session = accountSessions.computeIfAbsent(accountId, id -> new SessionState());
        if ((session.cookie == null || session.cookie.trim().isEmpty())
                && cookieFromDb != null && !cookieFromDb.trim().isEmpty()) {
            synchronized (session.lock) {
                // 锁内必须二次检查，避免并发 Cookie 更新完成后又被旧数据库快照覆盖。
                if (session.cookie == null || session.cookie.trim().isEmpty()) {
                    session.cookie = sanitizeCookie(cookieFromDb.trim());
                    session.token = extractToken(session.cookie);
                    session.generation++;
                }
            }
        }
    }

    /**
     * 更新指定账号的 Cookie（内存会话 + 数据库持久化），并刷新 _m_h5_tk Token。
     */
    public void reloadAccountCookie(Long accountId, String cookie) {
        if (accountId == null) {
            throw new IllegalArgumentException("账号 ID 不能为空");
        }
        if (cookie == null || cookie.trim().isEmpty()) {
            throw new IllegalArgumentException("Cookie 不能为空");
        }
        String trimmed = sanitizeCookie(cookie.trim());
        if (trimmed.length() > 32768) {
            throw new IllegalArgumentException("Cookie 长度异常（超过 32768 字符）");
        }
        String identityHash = sessionIdentityHash(trimmed);
        // 先持久化，数据库写入失败时内存维持旧值，接口明确失败。
        persistAccountCookieStrict(accountId, trimmed, identityHash);
        replaceAccountSession(accountId, trimmed);
        log.info("闲鱼卖家账号[{}] Cookie 已更新（会话身份已校验）", accountId);
    }

    /** 数据库事务成功后替换账号缓存；不执行持久化，供账号服务保证提交顺序。 */
    public void replaceAccountSession(Long accountId, String cookie) {
        if (accountId == null) {
            throw new IllegalArgumentException("账号 ID 不能为空");
        }
        String trimmed = sanitizeCookie(cookie == null ? null : cookie.trim());
        sessionIdentityHash(trimmed);
        SessionState session = accountSessions.computeIfAbsent(accountId, id -> new SessionState());
        synchronized (session.lock) {
            session.cookie = trimmed;
            session.token = extractToken(session.cookie);
            session.generation++;
        }
    }

    /** 停用/删除账号后清理内存凭据；正在返回的旧请求会因代际/实例不匹配而被忽略。 */
    public void evictAccountSession(Long accountId) {
        if (accountId != null) {
            accountSessions.remove(accountId);
        }
    }

    /**
     * 发送账号级 Mtop 请求（POST）。会话类错误自动刷新 Token 后最多重试一次。
     * 与无参 {@link #execute(String, Map)} 完全独立，互不影响。
     */
    public JsonNode execute(Long accountId, String api, Map<String, Object> data) throws IOException {
        if (accountId == null) {
            throw new IllegalArgumentException("账号 ID 不能为空");
        }
        SessionState session = accountSessions.computeIfAbsent(accountId, id -> new SessionState());
        String dataJson = objectMapper.writeValueAsString(
                data == null ? Collections.emptyMap() : data);
        try {
            return executeAccountWithRetry(accountId, session, api, dataJson, false);
        } catch (SellerSessionExpiredException e) {
            recordAccountSessionStatus(accountId, "EXPIRED", sessionErrorCode(e));
            throw e;
        } catch (SellerPermissionDeniedException e) {
            recordAccountSessionStatus(accountId, "ERROR", "PERMISSION_DENIED");
            throw e;
        } catch (IOException e) {
            recordAccountSessionStatus(accountId, "ERROR", classifyIoError(e));
            throw e;
        }
    }

    /**
     * 轻量身份心跳：使用卖家工作台自身的登录商户信息接口读取店铺名和头像。
     * 成功即证明 Cookie 当前可用，并触发既有 Set-Cookie 合并与落库。
     */
    public Map<String, Object> verifyAccountSession(Long accountId) throws IOException {
        JsonNode json = execute(accountId, API_LOGIN_MERCHANT_INFO, Collections.emptyMap());
        JsonNode base = json.path("data").path("data").path("base");
        Map<String, Object> identity = new LinkedHashMap<>();
        identity.put("displayName", textOrNull(base, "displayName"));
        identity.put("displayNick", textOrNull(base, "displayNick"));
        identity.put("avatar", textOrNull(base, "avatar"));
        return identity;
    }

    /**
     * 以隔离会话验证 Agent 提供的 Cookie，并在内存中合并上游返回的 Set-Cookie。
     *
     * <p>验证期间不触碰账号缓存和数据库；调用方仅在店铺身份确认后才能持久化返回的
     * 完整 Cookie。这样错误账号、过期会话和跨店铺 Cookie 都不会覆盖当前 ERP 会话。</p>
     */
    public VerifiedSellerCookie verifyAndRefreshSellerCookie(String rawCookie) throws IOException {
        String sanitized = sanitizeCookie(rawCookie == null ? null : rawCookie.trim());
        if (sanitized == null || sanitized.isEmpty()) {
            throw new IllegalArgumentException("Cookie 不能为空");
        }
        if (sanitized.length() > 32768) {
            throw new IllegalArgumentException("Cookie 长度异常（超过 32768 字符）");
        }
        sessionIdentityHash(sanitized);
        SessionState detached = new SessionState();
        detached.cookie = sanitized;
        detached.token = extractToken(sanitized);
        detached.generation = 1L;
        JsonNode json = executeDetachedSessionWithRetry(detached, API_LOGIN_MERCHANT_INFO, "{}", false);
        JsonNode base = json.path("data").path("data").path("base");
        Map<String, Object> identity = new LinkedHashMap<>();
        identity.put("displayName", textOrNull(base, "displayName"));
        identity.put("displayNick", textOrNull(base, "displayNick"));
        identity.put("avatar", textOrNull(base, "avatar"));
        return new VerifiedSellerCookie(detached.cookie, identity);
    }

    private static String textOrNull(JsonNode node, String field) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        String value = node.path(field).asText(null);
        return value == null || value.trim().isEmpty() ? null : value;
    }

    private JsonNode executeAccountWithRetry(Long accountId, SessionState session, String api,
                                              String dataJson, boolean retried) throws IOException {
        RequestSnapshot snapshot;
        synchronized (session.lock) {
            snapshot = new RequestSnapshot(session.cookie, session.token, session.generation);
        }
        long t = System.currentTimeMillis();
        String sign = generateSign(snapshot.token, String.valueOf(t), APP_KEY, dataJson);
        HttpPost post = buildAccountPost(api, dataJson, t, sign, snapshot.cookie);

        String body;
        Header[] setCookieHeaders;
        try (CloseableHttpResponse response = httpClient.execute(post)) {
            setCookieHeaders = response.getHeaders("Set-Cookie");
            HttpEntity entity = response.getEntity();
            body = entity != null ? EntityUtils.toString(entity, StandardCharsets.UTF_8) : "";
        }

        updateAccountFromSetCookie(accountId, session, setCookieHeaders, snapshot.generation);

        JsonNode json;
        try {
            json = objectMapper.readTree(body);
        } catch (Exception e) {
            throw new IOException("Mtop 响应非 JSON，已脱敏: " + redact(body));
        }

        String retCode = firstRetCode(json);
        if (retCode == null) {
            throw new IOException("Mtop 响应缺少 ret 状态");
        }
        if (isPermissionError(retCode, json)) {
            throw new SellerPermissionDeniedException(
                    "闲鱼卖家中心无权限访问（ret=" + retCode + "）。"
                            + "请确认当前账号能正常打开 "
                            + "https://seller.goofish.com/?site=COMMONPRO#/seller-trade/order-manage");
        }
        if (isSessionError(retCode, json)) {
            if (!retried) {
                log.warn("闲鱼卖家会话异常（账号={}, {}），已刷新 Cookie/Token，最多重试一次", accountId, retCode);
                return executeAccountWithRetry(accountId, session, api, dataJson, true);
            }
            throw new SellerSessionExpiredException(
                    "闲鱼卖家会话已过期（ret=" + retCode + "）。请重新登录该账号卖家中心，并更新 Cookie");
        }
        if (!"SUCCESS".equalsIgnoreCase(retCode)) {
            throw new IOException("Mtop 上游请求失败（ret=" + redact(retCode) + "）");
        }
        recordAccountSessionStatus(accountId, "VALID", null);
        return json;
    }

    /** 与账号级执行相同的 Mtop 语义，但 Set-Cookie 只更新临时会话。 */
    private JsonNode executeDetachedSessionWithRetry(SessionState session, String api,
                                                      String dataJson, boolean retried) throws IOException {
        RequestSnapshot snapshot;
        synchronized (session.lock) {
            snapshot = new RequestSnapshot(session.cookie, session.token, session.generation);
        }
        long t = System.currentTimeMillis();
        String sign = generateSign(snapshot.token, String.valueOf(t), APP_KEY, dataJson);
        HttpPost post = buildAccountPost(api, dataJson, t, sign, snapshot.cookie);
        String body;
        Header[] setCookieHeaders;
        try (CloseableHttpResponse response = httpClient.execute(post)) {
            setCookieHeaders = response.getHeaders("Set-Cookie");
            HttpEntity entity = response.getEntity();
            body = entity != null ? EntityUtils.toString(entity, StandardCharsets.UTF_8) : "";
        }
        mergeDetachedSetCookie(session, setCookieHeaders, snapshot.generation);
        JsonNode json;
        try {
            json = objectMapper.readTree(body);
        } catch (Exception e) {
            throw new IOException("Mtop 响应非 JSON，已脱敏: " + redact(body));
        }
        String retCode = firstRetCode(json);
        if (retCode == null) throw new IOException("Mtop 响应缺少 ret 状态");
        if (isPermissionError(retCode, json)) {
            throw new SellerPermissionDeniedException("闲鱼卖家中心无权限访问（ret=" + retCode + "）");
        }
        if (isSessionError(retCode, json)) {
            if (!retried) {
                return executeDetachedSessionWithRetry(session, api, dataJson, true);
            }
            throw new SellerSessionExpiredException("闲鱼卖家会话已过期（ret=" + retCode + "）");
        }
        if (!"SUCCESS".equalsIgnoreCase(retCode)) {
            throw new IOException("Mtop 上游请求失败（ret=" + redact(retCode) + "）");
        }
        return json;
    }

    private void mergeDetachedSetCookie(SessionState session, Header[] setCookieHeaders, long requestGeneration) {
        if (setCookieHeaders == null || setCookieHeaders.length == 0) return;
        Map<String, String> updated = new LinkedHashMap<>();
        for (Header header : setCookieHeaders) {
            String value = header == null ? null : header.getValue();
            if (value == null) continue;
            String pair = value.split(";", 2)[0].trim();
            int eq = pair.indexOf('=');
            if (eq > 0) updated.put(pair.substring(0, eq).trim(), pair.substring(eq + 1));
        }
        if (updated.isEmpty()) return;
        synchronized (session.lock) {
            if (session.generation != requestGeneration) return;
            Map<String, String> map = parseCookieMap(session.cookie);
            boolean changed = false;
            for (Map.Entry<String, String> entry : updated.entrySet()) {
                changed |= !Objects.equals(map.put(entry.getKey(), entry.getValue()), entry.getValue());
            }
            if (changed) {
                session.cookie = formatCookie(map);
                session.token = extractToken(session.cookie);
                session.generation++;
            }
        }
    }


    private static String classifyIoError(IOException error) {
        String message = error == null ? "" : String.valueOf(error.getMessage()).toLowerCase();
        if (message.contains("timed out") || message.contains("timeout")) {
            return "NETWORK_TIMEOUT";
        }
        if (message.contains("non json") || message.contains("非 json")) {
            return "INVALID_RESPONSE";
        }
        return "NETWORK_IO";
    }

    private static String sessionErrorCode(Throwable error) {
        String message = error == null ? "" : String.valueOf(error.getMessage());
        for (String code : SESSION_ERROR_CODES) {
            if (message.contains(code)) {
                return code;
            }
        }
        return "SESSION_EXPIRED";
    }

    /** 仅持久化诊断状态；所有异常均吞掉，避免状态记录覆盖原有业务结果。 */
    private void recordAccountSessionStatus(Long accountId, String status, String errorCode) {
        if (accountRepository == null || accountId == null) {
            return;
        }
        try {
            accountRepository.update(null,
                    new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<com.dji.entity.XianyuSellerAccount>()
                            .eq(com.dji.entity.XianyuSellerAccount::getId, accountId)
                            .set(com.dji.entity.XianyuSellerAccount::getSessionStatus, status)
                            .set(com.dji.entity.XianyuSellerAccount::getSessionCheckedTime, LocalDateTime.now())
                            .set(com.dji.entity.XianyuSellerAccount::getSessionErrorCode, errorCode));
        } catch (Exception statusError) {
            log.warn("记录闲鱼卖家账号[{}]会话状态失败: {}", accountId, statusError.getMessage());
        }
    }

    private HttpPost buildAccountPost(String api, String dataJson, long t, String sign, String cookie) {
        String url = BASE_URL + "/" + API_PREFIX + "/" + api + "/" + DEFAULT_VERSION + "/";
        List<NameValuePair> params = new ArrayList<>();
        params.add(new BasicNameValuePair("appKey", APP_KEY));
        params.add(new BasicNameValuePair("jsv", JSV));
        params.add(new BasicNameValuePair("dataType", DATA_TYPE));
        params.add(new BasicNameValuePair("type", TYPE));
        params.add(new BasicNameValuePair("sessionOption", SESSION_OPTION));
        params.add(new BasicNameValuePair("t", String.valueOf(t)));
        params.add(new BasicNameValuePair("v", DEFAULT_VERSION));
        params.add(new BasicNameValuePair("accountSite", ACCOUNT_SITE));
        params.add(new BasicNameValuePair("timeout", String.valueOf(properties.getRequestTimeout())));
        params.add(new BasicNameValuePair("api", api));
        params.add(new BasicNameValuePair("sign", sign));
        params.add(new BasicNameValuePair("spm_cnt", SPM_CNT));
        params.add(new BasicNameValuePair("spm_pre", SPM_PRE));
        params.add(new BasicNameValuePair("log_id", ""));

        String query = params.stream()
                .map(p -> p.getName() + "=" + urlEncode(p.getValue()))
                .collect(Collectors.joining("&"));

        HttpPost post = new HttpPost(url + "?" + query);
        post.setHeader("Origin", SELLER_ORIGIN);
        post.setHeader("Referer", SELLER_REFERER);
        post.setHeader("Content-Type", "application/x-www-form-urlencoded");
        post.setHeader("User-Agent", USER_AGENT);
        post.setHeader("idle_site_biz_code", SELLER_BIZ_CODE);
        if (cookie != null && !cookie.trim().isEmpty()) {
            post.setHeader("Cookie", cookie);
        }
        post.setEntity(new UrlEncodedFormEntity(
                Collections.singletonList(new BasicNameValuePair("data", dataJson)),
                StandardCharsets.UTF_8));
        return post;
    }

    private boolean updateAccountFromSetCookie(Long accountId, SessionState session, Header[] setCookieHeaders,
                                               long requestGeneration) throws IOException {
        if (setCookieHeaders == null || setCookieHeaders.length == 0) {
            return false;
        }
        Map<String, String> updated = new LinkedHashMap<>();
        for (Header header : setCookieHeaders) {
            String value = header.getValue();
            if (value == null) {
                continue;
            }
            String pair = value.split(";")[0].trim();
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            updated.put(pair.substring(0, eq).trim(), pair.substring(eq + 1));
        }
        if (updated.isEmpty()) {
            return false;
        }
        synchronized (session.lock) {
            if (accountSessions.get(accountId) != session) {
                log.info("忽略账号[{}]已清理会话返回的 Set-Cookie", accountId);
                return false;
            }
            if (session.generation != requestGeneration) {
                log.info("忽略账号[{}]旧代请求返回的 Set-Cookie（requestGeneration={}, currentGeneration={}）",
                        accountId, requestGeneration, session.generation);
                return false;
            }
            Map<String, String> map = parseCookieMap(session.cookie);
            boolean changed = false;
            for (Map.Entry<String, String> entry : updated.entrySet()) {
                String prev = map.put(entry.getKey(), entry.getValue());
                if (!Objects.equals(prev, entry.getValue())) {
                    changed = true;
                }
            }
            if (changed) {
                String mergedCookie = formatCookie(map);
                String identityHash;
                try {
                    identityHash = sessionIdentityHash(mergedCookie);
                    persistAccountCookieStrict(accountId, mergedCookie, identityHash);
                } catch (RuntimeException e) {
                    throw new IOException("账号会话 Cookie 持久化失败", e);
                }
                session.cookie = mergedCookie;
                session.token = extractToken(mergedCookie);
                session.generation++;
            }
            return updated.containsKey(TOKEN_COOKIE_NAME);
        }
    }

    private void persistAccountCookieStrict(Long accountId, String cookie, String identityHash) {
        if (accountRepository == null || accountId == null) {
            return;
        }
        com.dji.entity.XianyuSellerAccount update = new com.dji.entity.XianyuSellerAccount();
        update.setId(accountId);
        update.setCookie(cookie);
        update.setSessionIdentityHash(identityHash);
        update.setCookieUpdatedTime(LocalDateTime.now());
        int affected = accountRepository.updateById(update);
        if (affected != 1) {
            throw new IllegalStateException("账号 Cookie 数据库更新未生效（accountId=" + accountId + "）");
        }
    }

    /**
     * 脱敏：截断并抹掉疑似敏感片段（Cookie 值、_m_h5_tk、sign、accessToken）。
     */
    static String redact(String text) {
        if (text == null || text.trim().isEmpty()) {
            return text;
        }
        String masked = text
                // JSON 与 name=value 两种语法都覆盖；保留字段名，删除实际值。
                .replaceAll("(?i)(\\\"?(?:_m_h5_tk|cookie2?|sign|access[_ -]?token)\\\"?\\s*[:=]\\s*\\\"?)[^\\\"&,;\\s}]+", "$1***")
                // 完整 Cookie 请求头/错误片段按整行清理，避免其中其它键值残留。
                .replaceAll("(?i)(cookie\\s*[:=]\\s*)[^\\r\\n]+", "$1***");
        return masked.length() > 300 ? masked.substring(0, 300) + "..." : masked;
    }
}
