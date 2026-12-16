package com.dji.config;

import com.dji.service.SchedulePlacementPlanner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class SchedulePlacementConfig {
    @Bean
    public SchedulePlacementPlanner schedulePlacementPlanner() {
        return new SchedulePlacementPlanner(20000, 5000);
    }
}
