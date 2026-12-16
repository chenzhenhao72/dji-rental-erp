package com.dji.config;

import com.dji.storage.StorageObjectKeyGenerator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneId;

@Configuration
public class StorageConfig {
    @Bean
    public StorageObjectKeyGenerator storageObjectKeyGenerator(StorageProperties properties) {
        return new StorageObjectKeyGenerator(Clock.systemUTC(), ZoneId.of(properties.getObjectKeyTimeZone()),
                () -> java.util.UUID.randomUUID().toString());
    }
}
