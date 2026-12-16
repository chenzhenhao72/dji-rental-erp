package com.dji.erp;

import lombok.extern.slf4j.Slf4j;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.util.TimeZone;

@EnableAsync
@EnableScheduling
@SpringBootApplication(scanBasePackages = "com.dji")
@MapperScan("com.dji.repository")
@Slf4j
public class DjiApplication {

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
        SpringApplication.run(DjiApplication.class, args);
    }

    @Bean
    public CommandLineRunner printProfile(org.springframework.core.env.Environment env) {
        return args -> {
            String[] activeProfiles = env.getActiveProfiles();
            String profile = activeProfiles.length > 0 ? activeProfiles[0] : "default";
            log.info("========================================");
            log.info("当前运行环境: {}", profile);
            log.info("========================================");
        };
    }
}
