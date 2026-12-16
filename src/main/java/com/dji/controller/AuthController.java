package com.dji.controller;

import com.dji.common.Result;
import com.dji.common.dto.LoginDTO;
import com.dji.common.vo.LoginVO;
import com.dji.security.AuthCookieService;
import com.dji.security.LoginUser;
import com.dji.service.AuthService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.validation.Valid;

/**
 * 认证接口
 */
@Api(tags = "认证管理")
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final AuthCookieService authCookieService;

    @Value("${jwt.expireTime}")
    private long expireTime;

    /** 用户登录 */
    @ApiOperation("用户登录")
    @PostMapping("/login")
    public Result<LoginVO> login(@Valid @RequestBody LoginDTO dto, HttpServletResponse response) {
        LoginVO vo = authService.login(dto);
        authCookieService.write(response, vo.getAccessToken(), (int) expireTime * 60);
        return Result.ok(vo);
    }

    /** 用户登出 — 拦截器已将LoginUser存入request */
    @ApiOperation("用户登出")
    @PostMapping("/logout")
    public Result<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        LoginUser loginUser = (LoginUser) request.getAttribute("loginUser");
        authService.logout(loginUser);
        authCookieService.clear(response);
        return Result.ok();
    }
}
