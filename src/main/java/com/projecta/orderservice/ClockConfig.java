package com.projecta.orderservice;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Gives the app one shared Clock.
 *
 * Code that calls Instant.now() directly is hard to test, because the time
 * changes on every run. With an injected Clock, tests can use a fixed time.
 */
@Configuration
public class ClockConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
