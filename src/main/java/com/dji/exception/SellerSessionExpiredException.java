package com.dji.exception;

/**
 * 闲鱼卖家中心会话过期/登录态失效。
 * 触发条件：FAIL_SYS_USER_VALIDATE / FAIL_SYS_TOKEN_EXPIRED / FAIL_SYS_SESSION_EXPIRED /
 * FAIL_SYS_TOKEN_EMPTY / FAIL_SYS_TOKEN_ILLEGAL / 登录跳转，且刷新 Token 后重试一次仍失败。
 */
public class SellerSessionExpiredException extends RuntimeException {

    public SellerSessionExpiredException(String message) {
        super(message);
    }
}
