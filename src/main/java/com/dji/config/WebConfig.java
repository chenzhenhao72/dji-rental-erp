package com.dji.config;

import com.dji.security.JwtAuthInterceptor;
import com.dji.security.RateLimitInterceptor;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.CollectionUtils;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;
import java.util.stream.Collectors;

@Configuration
@RequiredArgsConstructor
public class WebConfig implements WebMvcConfigurer {

    private final JwtAuthInterceptor jwtAuthInterceptor;
    private final RateLimitInterceptor rateLimitInterceptor;
    private final CorsProperties corsProperties;

    /** 站点主域名，统一在 application.yml 的 app.domain 配置 */
    @Value("${app.domain}")
    private String appDomain;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(jwtAuthInterceptor)
                .addPathPatterns("/api/**")
                .excludePathPatterns(
                        "/api/auth/login",
                        "/api/auth/login-config",
                        "/api/auth/captcha",
                        "/api/public/**",
                        "/api/xianyu/ingest",
                        "/api/xianyu/reconcile/candidates",
                        "/api/xianyu/payment/verify",
                        "/api/xianyu/seller/session/refresh",
                        "/api/xianyu/order-sync/exclusions",
                        "/api/logistics/delivery-query",
                        "/doc.html",
                        "/swagger-resources/**",
                        "/swagger-ui/**",
                        "/webjars/**",
                        "/v2/api-docs/**",
                        "/v3/api-docs/**"
                )
                .order(0);
        registry.addInterceptor(rateLimitInterceptor)
                .addPathPatterns(
                        "/api/public/**",
                        "/api/auth/login",
                        "/api/auth/captcha",
                        "/api/logistics/delivery-query",
                        "/api/xianyu/ingest",
                        "/api/xianyu/reconcile/candidates",
                        "/api/xianyu/payment/verify",
                        "/api/xianyu/seller/session/refresh",
                        "/api/xianyu/order-sync/exclusions"
                )
                .order(1);
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        List<String> configuredOrigins = corsProperties.getAllowedOrigins();
        // 现网仅 HTTP；生产也允许显式配置的 http(s) 来源，不再强制 https-only
        if (!CollectionUtils.isEmpty(configuredOrigins)) {
            configuredOrigins = configuredOrigins.stream()
                    .filter(origin -> origin != null
                            && (origin.startsWith("https://") || origin.startsWith("http://")))
                    .collect(Collectors.toList());
        }
        // 兜底同样从 app.domain 派生，避免换域名后这里残留旧域名
        String[] origins = CollectionUtils.isEmpty(configuredOrigins)
                ? new String[]{"http://" + appDomain, "https://" + appDomain}
                : configuredOrigins.toArray(new String[0]);
        registry.addMapping("/**")
                .allowCredentials(true)
                .allowedOrigins(origins)
                .allowedHeaders("*")
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .maxAge(3600);
    }
}
