package com.cricket.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties("auth")
public record AuthProperties(String issuer, Duration accessTokenTtl, Duration refreshTokenTtl, boolean cookieSecure,
                             String privateKey, Otp otp) {

    public record Otp(Duration ttl, int maxAttempts, Duration resendDelay, int maxPerHour, String fixedCode) { }
}
