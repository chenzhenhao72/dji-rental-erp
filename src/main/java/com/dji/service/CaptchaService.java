package com.dji.service;

import cn.hutool.captcha.CaptchaUtil;
import cn.hutool.captcha.LineCaptcha;
import com.dji.common.util.RedisUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;

import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class CaptchaService {

    private static final String KEY_PREFIX = "CAPTCHA_CODE:";
    private static final long TTL_SECONDS = 300;

    @Value("${auth.captcha.enabled:false}")
    private boolean enabled;

    private final RedisUtil redisUtil;

    public CaptchaResult generate() {
        if (!enabled) {
            return new CaptchaResult("", "");
        }

        LineCaptcha captcha = CaptchaUtil.createLineCaptcha(120, 40, 4, 50);
        String id = UUID.randomUUID().toString().replace("-", "");
        try {
            redisUtil.set(KEY_PREFIX + id, captcha.getCode().toLowerCase(), TTL_SECONDS);
        } catch (Exception e) {
            log.warn("验证码写入 Redis 失败", e);
        }
        String base64 = "data:image/png;base64," + captcha.getImageBase64();
        return new CaptchaResult(id, base64);
    }

    public boolean isEnabled() {
        return enabled;
    }

    public boolean verify(String id, String code) {
        if (id == null || code == null) return false;
        String key = KEY_PREFIX + id;
        String cached;
        try {
            cached = redisUtil.get(key);
        } catch (Exception e) {
            log.warn("验证码校验读取 Redis 失败", e);
            return false;
        }
        if (cached == null) return false;
        try {
            redisUtil.delete(key);
        } catch (Exception e) {
            log.warn("验证码删除 Redis key 失败", e);
        }
        return cached.equals(code.trim().toLowerCase());
    }

    public static class CaptchaResult {
        public final String captchaId;
        public final String captchaImage;

        public CaptchaResult(String captchaId, String captchaImage) {
            this.captchaId = captchaId;
            this.captchaImage = captchaImage;
        }
    }
}
