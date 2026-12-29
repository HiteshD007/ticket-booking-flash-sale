package com.cricket.gateway;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;

/**
 * "Is this token valid?" Bad requests stop here and never reach a service. "May this user do this?" is the
 * service's question; it checks the forwarded token again (D-030).
 */
@Configuration(proxyBeanMethods = false)
class SecurityConfig {

    @Bean
    SecurityWebFilterChain security(ServerHttpSecurity http) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)   // tokens are sent in a header, which other sites can't do
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .headers(h -> h.cache(ServerHttpSecurity.HeaderSpec.CacheSpec::disable))   // caching is the services' decision
                .authorizeExchange(a -> a
                        .pathMatchers("/actuator/health/**", "/actuator/prometheus", "/api/v1/auth/**").permitAll()
                        .pathMatchers(HttpMethod.GET, "/api/v1/matches/**", "/api/v1/stadiums/**").permitAll()
                        .pathMatchers(HttpMethod.POST, "/api/v1/webhooks/payment").permitAll()   // signed; payment-service checks it
                        .anyExchange().authenticated())   // a forgotten path is closed, not open
                .oauth2ResourceServer(o -> o.jwt(Customizer.withDefaults())
                        .authenticationEntryPoint((exchange, e) -> Problems.write(exchange, HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Please log in.")))
                .exceptionHandling(e -> e.authenticationEntryPoint((exchange, ex) ->
                        Problems.write(exchange, HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Please log in.")))
                .build();
    }
}
