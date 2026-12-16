package com.dji.security;

import cn.hutool.core.util.IdUtil;
import com.dji.common.util.RedisUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServletRequest;
import java.util.Date;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
@RequiredArgsConstructor
public class TokenService {

    private static final String KEY_PREFIX = "USER_TOKEN:";

    private final RedisUtil redisUtil;
    private final ObjectMapper objectMapper;

    @Value("${jwt.secret}")
    private String secret;

    @Value("${jwt.expireTime}")
    private long expireTime;

    public String createToken(LoginUser loginUser) {
        String tokenUid = IdUtil.fastSimpleUUID();
        loginUser.setTokenUid(tokenUid);

        Map<String, Object> claims = new ConcurrentHashMap<>();
        claims.put("tokenUid", tokenUid);
        claims.put("userId", loginUser.getId());

        String token = Jwts.builder()
                .setClaims(claims)
                .setExpiration(new Date(System.currentTimeMillis() + expireTime * 60 * 1000))
                .signWith(SignatureAlgorithm.HS512, secret)
                .compact();

        try {
            String json = objectMapper.writeValueAsString(loginUser);
            redisUtil.set(KEY_PREFIX + tokenUid, json, expireTime * 60);
        } catch (Exception e) {
            log.error("Token 写入 Redis 失败", e);
        }
        return token;
    }

    public LoginUser getLoginUser(HttpServletRequest request) {
        String token = request.getHeader("Authorization");
        if (token == null || token.isEmpty()) {
            Cookie[] cookies = request.getCookies();
            if (cookies != null) {
                for (Cookie c : cookies) {
                    if ("token".equals(c.getName())) {
                        token = c.getValue();
                        break;
                    }
                }
            }
        }
        if (token == null || token.isEmpty()) {
            return null;
        }
        try {
            Claims claims = Jwts.parser()
                    .setSigningKey(secret)
                    .parseClaimsJws(token)
                    .getBody();
            String tokenUid = claims.get("tokenUid", String.class);
            String json = redisUtil.get(KEY_PREFIX + tokenUid);
            if (json == null) return null;
            return objectMapper.readValue(json, LoginUser.class);
        } catch (Exception e) {
            log.debug("Token 解析失败: {}", e.getMessage());
            return null;
        }
    }

    public void deleteToken(LoginUser loginUser) {
        if (loginUser != null && loginUser.getTokenUid() != null) {
            redisUtil.delete(KEY_PREFIX + loginUser.getTokenUid());
        }
    }

    public void clearTokens() {
        Set<String> keys = redisUtil.keys(KEY_PREFIX + "*");
        redisUtil.delete(keys);
    }
}
