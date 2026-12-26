package com.cricket.auth.otp;

import com.cricket.auth.AuthProperties;
import com.cricket.auth.error.ApiException;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.List;

/**
 * One-time codes in Redis: they expire by themselves and are never worth keeping.
 * Six digits are easy to guess, so the limits are the real protection: 5 tries per code and 5 codes per hour
 * leave an attacker about a 0.06% chance per day. The code isn't hashed: a million possibilities hash in under a second.
 */
@Service
public class OtpService {

    private static final RedisScript<Long> STORE = script("""
            redis.call('DEL', KEYS[1])
            redis.call('HSET', KEYS[1], 'code', ARGV[1], 'attempts', 0)
            redis.call('PEXPIRE', KEYS[1], ARGV[2])
            return 1""");

    /** Atomic: parallel guesses can't get past the limit, and a correct code works once. */
    private static final RedisScript<Long> VERIFY = script("""
            local code = redis.call('HGET', KEYS[1], 'code')
            if not code then return 0 end
            if code == ARGV[1] then redis.call('DEL', KEYS[1]) return 1 end
            if redis.call('HINCRBY', KEYS[1], 'attempts', 1) >= tonumber(ARGV[2]) then redis.call('DEL', KEYS[1]) end
            return 0""");

    private static final RedisScript<Long> COUNT = script("""
            local n = redis.call('INCR', KEYS[1])
            if n == 1 then redis.call('EXPIRE', KEYS[1], 3600) end
            return n""");

    private final StringRedisTemplate redis;
    private final OtpSender sender;
    private final AuthProperties.Otp config;
    private final SecureRandom random = new SecureRandom();

    OtpService(StringRedisTemplate redis, OtpSender sender, AuthProperties props) {
        this.redis = redis;
        this.sender = sender;
        this.config = props.otp();
        if (!config.fixedCode().isEmpty()) {
            LoggerFactory.getLogger(OtpService.class).warn("DEV ONLY: every OTP is {}. Anyone can log in as anyone.", config.fixedCode());
        }
    }

    /** Returns the seconds until another code may be requested. */
    public long send(String phone) {
        Duration delay = config.resendDelay();
        if (delay.isPositive() && !Boolean.TRUE.equals(redis.opsForValue().setIfAbsent("otp-delay:" + phone, "1", delay))) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "OTP_TOO_SOON", "Please wait a moment before asking for another code.");
        }
        if (redis.execute(COUNT, List.of("otp-count:" + phone)) > config.maxPerHour()) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "OTP_LIMIT", "Too many codes for this number. Try again in an hour.");
        }
        String code = config.fixedCode().isEmpty() ? "%06d".formatted(random.nextInt(1_000_000)) : config.fixedCode();
        redis.execute(STORE, List.of(key(phone)), code, String.valueOf(config.ttl().toMillis()));
        sender.send(phone, code);
        return delay.toSeconds();
    }

    /** One answer for "wrong", "expired" and "too many tries": the difference would only help someone guessing. */
    public void verify(String phone, String code) {
        if (redis.execute(VERIFY, List.of(key(phone)), code, String.valueOf(config.maxAttempts())) != 1) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_OTP", "That code is wrong or has expired.");
        }
    }

    private static String key(String phone) { return "otp:" + phone; }

    private static RedisScript<Long> script(String lua) { return new DefaultRedisScript<>(lua, Long.class); }
}
