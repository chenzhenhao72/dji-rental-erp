package com.dji.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 闲鱼卖家中心 Mtop 同步配置（prefix: xianyu.seller）。
 */
@Data
@Component
@ConfigurationProperties(prefix = "xianyu.seller")
public class XianyuSellerProperties {

    /** 卖家同步总开关 */
    private boolean enabled = true;

    /** 启动兜底 Cookie（运行时优先读 Redis，见 cookieRedisKey） */
    private String cookie = "";

    /** Redis 中存放卖家 Cookie 的 key */
    private String cookieRedisKey = "xianyu:seller:cookie";

    /** 列表默认每页条数 */
    private int rowsPerPage = 20;

    /** 默认查询类型（仅 ALL / NOT_SHIP） */
    private String defaultQueryCode = "ALL";

    /** 全量翻页保护：最大页数 */
    private int maxPages = 50;

    /** 全量翻页保护：最大订单数 */
    private int maxOrders = 1000;

    /** 定时同步开关 */
    private boolean syncEnabled = false;

    /** 定时同步 cron */
    private String syncCron = "0 */10 * * * ?";

    private long startupSyncDelayMs = 30000L;

    /** 独立 Cookie 保活开关；与订单定时同步开关分离。 */
    private boolean keepAliveEnabled = true;

    /** Cookie 身份心跳 cron，默认每十五分钟一次。 */
    private String keepAliveCron = "0 */15 * * * ?";

    /** 同一账号两次成功身份心跳的最小间隔（分钟）。 */
    private int keepAliveMinIntervalMinutes = 10;

    /** Mtop 请求超时（毫秒） */
    private int requestTimeout = 20000;
}
