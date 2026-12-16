package com.dji.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 闲管家开放平台对接配置（prefix: xianguanjia）。
 *
 * <p>AppKey/AppSecret 是按店铺存的（见 {@link com.dji.entity.XianguanjiaAccount}），
 * 这里只放全局共用的部分：模块开关、接口地址和同步周期。</p>
 */
@Data
@Component
@ConfigurationProperties(prefix = "xianguanjia")
public class XianguanjiaProperties {

    /** 模块总开关 */
    private boolean enabled = true;

    /** 定时同步总开关；保留模块可用性与自动拉取开关的独立语义。 */
    private boolean syncEnabled = true;

    /** 闲管家开放平台生产地址 */
    private String baseUrl = "https://open.goofish.pro";

    /** 请求超时（毫秒） */
    private int requestTimeout = 15000;

    /** 列表默认每页条数 */
    private int pageSize = 20;

    /** 全量翻页保护：最大页数 */
    private int maxPages = 50;

    /** 定时同步 cron */
    private String syncCron = "0 */10 * * * ?";

    private long startupSyncDelayMs = 30000L;
}
