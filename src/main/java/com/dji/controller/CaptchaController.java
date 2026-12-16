package com.dji.controller;

import com.dji.common.Result;
import com.dji.service.CaptchaService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

@Api(tags = "验证码")
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class CaptchaController {

    private final CaptchaService captchaService;

    @ApiOperation("获取验证码")
    @GetMapping("/captcha")
    public Result<Map<String, Object>> captcha() {
        CaptchaService.CaptchaResult result = captchaService.generate();
        Map<String, Object> data = new HashMap<>();
        data.put("captchaEnabled", captchaService.isEnabled());
        if (captchaService.isEnabled()) {
            data.put("captchaId", result.captchaId);
            data.put("captchaImage", result.captchaImage);
        }
        return Result.ok(data);
    }

    @ApiOperation("登录配置")
    @GetMapping("/login-config")
    public Result<Map<String, Object>> loginConfig() {
        Map<String, Object> data = new HashMap<>();
        data.put("captchaEnabled", captchaService.isEnabled());
        return Result.ok(data);
    }
}
