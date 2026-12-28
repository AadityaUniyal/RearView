package io.github.aadityauniyal.rearview.api;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** What the API is built from. */
@Configuration(proxyBeanMethods = false)
public class ApiConfiguration {

    /** Every time the API reports comes from this clock, so tests can fix it. */
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
