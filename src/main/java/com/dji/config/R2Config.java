package com.dji.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.net.URI;

@Configuration
@ConditionalOnProperty(prefix = "storage", name = "provider", havingValue = "r2", matchIfMissing = true)
public class R2Config {
    @Lazy
    @Bean(destroyMethod = "close")
    public S3Client r2S3Client(R2Properties properties) {
        validate(properties);
        return S3Client.builder()
                .endpointOverride(URI.create(properties.getEndpoint()))
                .region(Region.of(properties.getRegion()))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(
                        properties.getAccessKeyId(), properties.getSecretAccessKey())))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .build();
    }

    @Lazy
    @Bean(destroyMethod = "close")
    public S3Presigner r2S3Presigner(R2Properties properties) {
        validate(properties);
        return S3Presigner.builder()
                .endpointOverride(URI.create(properties.getEndpoint()))
                .region(Region.of(properties.getRegion()))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(
                        properties.getAccessKeyId(), properties.getSecretAccessKey())))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .build();
    }
    private void validate(R2Properties properties) {
        require("R2_ACCOUNT_ID", properties.getAccountId());
        require("R2_ENDPOINT", properties.getEndpoint());
        require("R2_ACCESS_KEY_ID", properties.getAccessKeyId());
        require("R2_SECRET_ACCESS_KEY", properties.getSecretAccessKey());
        require("R2_BUCKET", properties.getBucket());
        require("R2_PUBLIC_BASE_URL", properties.getPublicBaseUrl());
    }

    private void require(String name, String value) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalStateException(name + " is required when STORAGE_PROVIDER=r2");
        }
    }
}
