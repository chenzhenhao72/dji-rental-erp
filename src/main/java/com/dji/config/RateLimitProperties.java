package com.dji.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "rate.limit")
public class RateLimitProperties {
    private int maxRequests = 60;
    private long windowSeconds = 60;
}
