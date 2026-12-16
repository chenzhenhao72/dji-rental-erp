package com.dji.exception;

/**
 * 闲鱼卖家中心权限不足（PERMISSION_EXCEPTION / 无权限访问）。
 * 通常表示当前账号无法访问卖家中心的「订单管理」页面。
 */
public class SellerPermissionDeniedException extends RuntimeException {

    public SellerPermissionDeniedException(String message) {
        super(message);
    }
}
