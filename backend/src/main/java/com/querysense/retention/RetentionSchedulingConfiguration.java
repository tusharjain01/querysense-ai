package com.querysense.retention;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@Profile("!smoke")
@ConditionalOnProperty(prefix = "querysense.retention", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableScheduling
class RetentionSchedulingConfiguration {}
