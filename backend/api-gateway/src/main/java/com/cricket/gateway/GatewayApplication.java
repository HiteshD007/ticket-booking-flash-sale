package com.cricket.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.cloud.gateway.config.HttpClientCustomizer;
import org.springframework.context.annotation.Bean;

import java.time.Duration;

@SpringBootApplication
@ConfigurationPropertiesScan
public class GatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }

    /**
     * Load balancing over DNS: with two instances, `main-service` has two addresses. Take turns between them, and ask
     * again every 5 s (Docker says 10 min), so new and removed instances are noticed without a restart.
     */
    @Bean
    HttpClientCustomizer roundRobinDns() {
        return client -> client.resolver(dns -> dns
                .roundRobinSelection(true)
                .cacheMaxTimeToLive(Duration.ofSeconds(5))
                .queryTimeout(Duration.ofSeconds(1)));   // a stopped service has no address: say so quickly
    }
}
