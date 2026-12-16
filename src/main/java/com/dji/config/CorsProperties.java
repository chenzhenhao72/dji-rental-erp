package com.dji.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Data
@Component
@ConfigurationProperties(prefix = "cors")
public class CorsProperties {
    /** 允许的前端 Origin 白名单 */
    private List<String> allowedOrigins = new ArrayList<>();
}
