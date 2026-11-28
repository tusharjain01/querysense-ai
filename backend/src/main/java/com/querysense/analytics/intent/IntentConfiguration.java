package com.querysense.analytics.intent;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("!smoke")
class IntentConfiguration {
    @Bean
    Clock intentClock() {
        return Clock.systemUTC();
    }
}
