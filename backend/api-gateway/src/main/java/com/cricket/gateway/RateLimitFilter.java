package com.cricket.gateway;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;
import org.springframework.cloud.gateway.support.ipresolver.XForwardedRemoteAddressResolver;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.security.Principal;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 429 for a client that sends too much, before any service sees the request (D-044). Counted in Redis, so all gateway
 * instances share one count. Uses Spring's RedisRateLimiter (a token bucket in Lua) but not its ready-made filter:
 * that one answers with an empty body, and needs a separate route per limit.
 */
@Component
@Order(-100)   // before the filters that call the service
class RateLimitFilter implements GlobalFilter {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);
    private static final Duration REDIS_PATIENCE = Duration.ofMillis(250);

    private record Rule(String name, RateLimitProperties.Bucket bucket, String client) { }

    /**
     * Each proxy appends the address it sees to X-Forwarded-For. Counted from the end, only as many entries as we have
     * proxies are ours; a client can invent the others. nginx alone: 1. With the Kubernetes ingress behind it: 2.
     */
    private final XForwardedRemoteAddressResolver clientIp;
    private final RedisRateLimiter limiter;
    private final RateLimitProperties props;
    private final AtomicLong lastWarning = new AtomicLong();

    RateLimitFilter(RedisRateLimiter limiter, RateLimitProperties props) {
        this.limiter = limiter;
        this.props = props;
        this.clientIp = XForwardedRemoteAddressResolver.maxTrustedIndex(props.trustedProxies());
        register("login", props.login());
        register("checkout", props.checkout());
        register("user", props.user());
        register("anonymous", props.anonymous());
    }

    private void register(String name, RateLimitProperties.Bucket b) {
        limiter.getConfig().put(name, new RedisRateLimiter.Config().setReplenishRate(b.perSecond()).setBurstCapacity(b.burst()).setRequestedTokens(b.cost()));
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String path = exchange.getRequest().getPath().value();
        // Signed by the gateway company; refusing one would only delay somebody's booking.
        if (path.equals("/api/v1/webhooks/payment")) return chain.filter(exchange);

        return exchange.getPrincipal().map(Principal::getName).defaultIfEmpty("")
                .map(user -> ruleFor(exchange, path, user))
                .flatMap(rule -> limiter.isAllowed(rule.name(), rule.client())
                        .timeout(REDIS_PATIENCE)
                        // Redis down: Spring's limiter answers "allowed" with -1 tokens left. A broken limiter mustn't take the site down.
                        .doOnNext(r -> { if ("-1".equals(r.getHeaders().get(RedisRateLimiter.REMAINING_HEADER))) warnUnchecked(); })
                        .map(r -> r.isAllowed())
                        .onErrorResume(e -> {   // too slow: the same
                            warnUnchecked();
                            return Mono.just(true);
                        })
                        .flatMap(allowed -> allowed ? chain.filter(exchange) : refuse(exchange, rule)));
    }

    /** Once a minute, not once per request: Spring's own message is switched off in application.yaml for that reason. */
    private void warnUnchecked() {
        long now = System.nanoTime(), last = lastWarning.get();
        if ((last == 0 || now - last > Duration.ofMinutes(1).toNanos()) && lastWarning.compareAndSet(last, now)) {
            log.warn("Redis doesn't answer: requests pass without a rate limit");
        }
    }

    private Rule ruleFor(ServerWebExchange exchange, String path, String user) {
        boolean post = exchange.getRequest().getMethod() == HttpMethod.POST;
        if (post && (path.equals("/api/v1/auth/otp") || path.equals("/api/v1/auth/login"))) return new Rule("login", props.login(), ip(exchange));
        if (user.isEmpty()) return new Rule("anonymous", props.anonymous(), ip(exchange));
        if (post && (path.equals("/api/v1/bookings") || path.matches("/api/v1/bookings/[^/]+/payments"))) return new Rule("checkout", props.checkout(), user);
        return new Rule("user", props.user(), user);
    }

    private String ip(ServerWebExchange exchange) {
        var address = clientIp.resolve(exchange);
        return address == null || address.getAddress() == null ? "unknown" : address.getAddress().getHostAddress();
    }

    private Mono<Void> refuse(ServerWebExchange exchange, Rule rule) {
        log.info("429 {} for {}", rule.name(), rule.client());
        long seconds = rule.bucket().secondsPerRequest();
        exchange.getResponse().getHeaders().set("Retry-After", Long.toString(seconds));
        return Problems.write(exchange, HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many requests. Wait a few seconds and try again.");
    }
}
