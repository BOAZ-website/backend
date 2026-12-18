package com.boaz.backend.domain.attendance.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(ScoreRuleProperties.class)
public class ScoreRuleConfig {
}
