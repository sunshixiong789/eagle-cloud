package com.eagle.system.file.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
class FileTimeConfiguration {
    @Bean
    @ConditionalOnMissingBean(Clock.class)
    Clock fileClock() {
        return Clock.systemDefaultZone();
    }
}
