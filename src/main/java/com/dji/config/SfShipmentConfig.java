package com.dji.config;

import com.dji.service.sf.SfShipmentApiCodec;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class SfShipmentConfig {
    @Bean
    public SfShipmentApiCodec sfShipmentApiCodec(ObjectMapper objectMapper) {
        return new SfShipmentApiCodec(objectMapper);
    }
}
