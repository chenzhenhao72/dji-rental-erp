package com.dji.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "jd")
public class JdProperties {
    /** Userscript 自动导入鉴权密钥 */
    private String importKey = "";
    /** 京东物流公开查询页 URL 前缀 */
    private String searchUrl = "https://www.jdl.com/orderSearch/?waybillCodes=";
    /** Playwright 侧车服务地址 */
    private String playwrightUrl = "http://127.0.0.1:3001";
    /** 京东物流开放平台（Phase 2，申请通过后启用） */
    private OfficialApi officialApi = new OfficialApi();

    @Data
    public static class OfficialApi {
        private boolean enabled = false;
        private String appKey = "";
        private String appSecret = "";
        private String accessToken = "";
        private String apiUrl = "https://api.jdl.com/jd/tracking/query";
    }
}
