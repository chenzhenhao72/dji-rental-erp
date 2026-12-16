package com.dji.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "storage")
public class StorageProperties {
    /** Production defaults to R2; OSS is available only when explicitly selected. */
    private String provider = "r2";
    private String objectKeyTimeZone = "Asia/Shanghai";
    private String defaultCacheControl = "";
}
