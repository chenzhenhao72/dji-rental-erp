package com.dji.common.dto.xianyu.seller;

import lombok.Data;

/**
 * 卖家中心 Cookie 更新请求。
 */
@Data
public class SellerCookieUpdateRequest {
    /** 登录 seller.goofish.com 后的完整 Cookie 字符串 */
    private String cookie;
}
