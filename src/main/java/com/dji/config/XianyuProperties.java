package com.dji.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "xianyu")
public class XianyuProperties {
    private Long appKey;
    private String appSecret;
    /** Agent / 定时任务入库共享密钥 */
    private String ingestKey;
    /** 独立卖家 Cookie 采集器密钥；不得复用订单入库密钥。 */
    private String sellerSessionRefreshKey;
    /** 是否强制时间戳、nonce 和 HMAC-SHA256 签名 */
    private boolean ingestRequireSignature;
    /** 请求时间戳允许偏差（秒） */
    private long ingestTimestampToleranceSeconds = 300;

    /**
     * 闲鱼订单入库数据源：
     * mtop（卖家中心 Mtop 直连，默认）/ third-party（open.goofish.pro 开放平台）/ auto（mtop 优先，失败回退第三方）。
     */
    private String ingestSource = "mtop";
}
