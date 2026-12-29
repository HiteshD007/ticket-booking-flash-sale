package com.cricket.gateway;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Token buckets. A bucket holds up to `burst` tokens and gets `perSecond` new ones; a request takes `cost`.
 * So the lasting rate is perSecond / cost: 1 per second with cost 2 = one request every 2 s.
 *
 * @param trustedProxies how many of our own proxies a request passes before it gets here; see RateLimitFilter
 * @param login     asking for and entering codes, per IP (nobody is logged in yet). Each phone has its own limits too
 * @param checkout  booking and paying, per user
 * @param user      everything else, per user
 * @param anonymous everything else, per IP. Generous: a mobile network hides thousands of people behind one address
 */
@ConfigurationProperties("rate-limit")
record RateLimitProperties(int trustedProxies, Bucket login, Bucket checkout, Bucket user, Bucket anonymous) {

    record Bucket(int perSecond, int burst, int cost) {
        Bucket {
            if (perSecond < 1 || cost < 1 || burst < cost) throw new IllegalArgumentException("Bucket could never let a request through");
        }
        long secondsPerRequest() { return Math.max(1, Math.ceilDiv(cost, perSecond)); }
    }
}
