package com.dji.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * 生产启动 fail-fast：必须配置高强度 ingest-key（环境变量或 application-prod 默认值）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class XianyuIngestKeyValidator implements ApplicationRunner {

    private final XianyuProperties xianyuProperties;
    private final Environment environment;

    @Override
    public void run(ApplicationArguments args) {
        if (!environment.acceptsProfiles(Profiles.of("prod"))) {
            return;
        }
        String secret = xianyuProperties.getIngestKey();
        if (!isValidProdSecret(secret)) {
            throw new IllegalStateException(
                    "生产环境未配置有效 xianyu.ingest-key / XIANYU_INGEST_KEY（≥32 位高熵）；"
                            + "请与 Agent ERP_INGEST_PROD_KEY 保持一致");
        }
        log.info("生产闲鱼入库密钥启动校验通过（长度={}）", secret.trim().length());
    }

    static boolean isValidProdSecret(String secret) {
        if (secret == null || secret.trim().isEmpty()) return false;
        String value = secret.trim();
        String lower = value.toLowerCase();
        long distinctChars = value.chars().distinct().count();
        return value.length() >= 32
                && distinctChars >= 10
                && !lower.contains("change-me")
                && !lower.contains("password")
                && !lower.contains("default")
                && !lower.contains("dji-dev");
    }
}
