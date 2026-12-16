package com.dji.security;

import com.dji.common.Result;
import com.dji.common.util.RedisUtil;
import com.dji.config.RateLimitProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

@Component
@RequiredArgsConstructor
public class RateLimitInterceptor implements HandlerInterceptor {

    private static final String KEY_PREFIX = "RATE_LIMIT:";

    private final RateLimitProperties properties;
    private final RedisUtil redisUtil;
    private final ObjectMapper objectMapper;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws IOException {
        String ip = getClientIp(request);
        long now = System.currentTimeMillis();
        long windowSeconds = properties.getWindowSeconds();
        String key = KEY_PREFIX + ip + ":" + (now / (windowSeconds * 1000));

        long count;
        try {
            count = redisUtil.increment(key, windowSeconds + 1);
        } catch (Exception e) {
            // Redis 不可用时降级放行，不阻塞正常请求
            return true;
        }

        if (count > properties.getMaxRequests()) {
            response.setStatus(429);
            response.setContentType("application/json;charset=UTF-8");
            objectMapper.writeValue(response.getWriter(), Result.fail("请求过于频繁，请稍后再试"));
            return false;
        }
        return true;
    }

    private String getClientIp(HttpServletRequest request) {
        // Only a local reverse proxy may provide forwarding headers. Direct clients
        // must not be able to create an arbitrary rate-limit key.
        if (!isLocalProxy(request.getRemoteAddr())) {
            return request.getRemoteAddr();
        }
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isEmpty() && !"unknown".equalsIgnoreCase(xff)) {
            return xff.split(",")[0].trim();
        }
        String xri = request.getHeader("X-Real-IP");
        if (xri != null && !xri.isEmpty() && !"unknown".equalsIgnoreCase(xri)) {
            return xri;
        }
        return request.getRemoteAddr();
    }

    private boolean isLocalProxy(String remoteAddr) {
        return "127.0.0.1".equals(remoteAddr)
                || "::1".equals(remoteAddr)
                || "0:0:0:0:0:0:0:1".equals(remoteAddr);
    }
}
