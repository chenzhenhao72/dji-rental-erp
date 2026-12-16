package com.dji.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Data
@Component
@ConfigurationProperties(prefix = "niuniu")
public class NiuniuProperties {

    private String baseUrl = "https://nnmypc.ffaa.cn";
    private String username;
    private String password;
    private boolean syncEnabled;
    private String syncCron = "0 */5 * * * ?";
    private long startupSyncDelayMs = 30000L;
    private int pageSize = 100;
    private int maxPages = 100;
    private boolean riskSyncEnabled = true;
    private long riskRefreshMs = 1800000L;
    private int riskCacheMinutes = 30;

    public boolean isConfigured() {
        return StringUtils.hasText(username) && StringUtils.hasText(password);
    }
}
